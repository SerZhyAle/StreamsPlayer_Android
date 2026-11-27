package com.sza.streamsplayer.data.broadcast

import android.content.Context
import com.google.gson.Gson
import com.sza.streamsplayer.data.exchange.BroadcastDescriptorOrigin
import com.sza.streamsplayer.data.exchange.security.KeyCipher
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Persists live broadcast descriptors for imported stream channels so that playback can
 * resolve their transport endpoints (LAN, RELAY, TUNNEL) and target latency.
 *
 * S0032 scope 3, carried from FastMediaSorter S4675 in this store's shape: a saved descriptor never holds a relay group
 * key or a tunnel pin in clear text. Both move into the seal's `box`, sealed by [cipher] and read back before the clear
 * form is dropped. Reading opens the boxes; a box that will not open leaves its seal without keys, which no route plays,
 * so the descriptor and its LAN endpoints stay and nothing falls back to clear server bytes. A descriptor an older build
 * saved with clear keys is re-written boxed the first time it is read.
 */
@Singleton
class BroadcastDescriptorStore @Inject constructor(
    @ApplicationContext context: Context,
    private val cipher: KeyCipher,
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // Where each descriptor came from, for the broadcast open line; a file of its own, so the descriptor file holds
    // descriptors alone.
    private val origins = context.getSharedPreferences(ORIGINS_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()

    // DEVICE-EXCHANGE item BF: an own broadcast's pair is held in this process's memory only, never in the preferences.
    private val ownPairs = ConcurrentHashMap<String, BroadcastCredentialsDto>()

    // A descriptor whose keys could not be boxed is written without them and kept whole here for this process only.
    private val unboxed = ConcurrentHashMap<String, BroadcastDescriptorDto>()

    fun saveDescriptor(
        url: String,
        sourceId: String?,
        dto: BroadcastDescriptorDto,
        origin: BroadcastDescriptorOrigin = BroadcastDescriptorOrigin.UNRECORDED,
    ) {
        val own = dto.credentials
        if (own == null) ownPairs.remove(url.trim()) else ownPairs[url.trim()] = own
        val clear = dto.copy(credentials = null)
        val boxed = protect(clear)
        if (boxed == null) unboxed[url.trim()] = clear else unboxed.remove(url.trim())
        val json = gson.toJson(boxed ?: withoutSecrets(clear))
        val editor = prefs.edit().putString(urlKey(url), json)
        sourceId?.takeIf { it.isNotBlank() }?.let {
            editor.putString(sourceIdKey(it), json)
        }
        editor.apply()
        // A save of an unknown origin forgets the one an earlier save of this address recorded.
        if (origin == BroadcastDescriptorOrigin.UNRECORDED) origins.edit().remove(urlKey(url)).apply()
        else origins.edit().putString(urlKey(url), origin.label).apply()
        Timber.d("S0020: saved broadcast descriptor for url=${BroadcastDescriptorParser.COMPRESSED_PREFIX}")
    }

    /** The label of where [url]'s descriptor came from, or null when the build that saved it kept none. */
    fun originLabel(url: String): String? = origins.getString(urlKey(url), null)

    fun getByUrl(url: String): BroadcastDescriptorDto? {
        val stored = unboxed[url.trim()] ?: read(urlKey(url))
        return ownPairs[url.trim()]?.let { stored?.copy(credentials = it) } ?: stored
    }

    fun getBySourceId(sourceId: String): BroadcastDescriptorDto? = read(sourceIdKey(sourceId))

    /**
     * LIVE-BROADCAST item S: [url]'s link stopped waiting - its broadcast started or its `until` passed - so its
     * descriptor is kept without the `pending` marker and the next open walks it at once. Where it came from stays.
     */
    fun clearPending(url: String) {
        val stored = getByUrl(url)?.takeIf { it.pending != null } ?: return
        val origin = BroadcastDescriptorOrigin.fromLabel(originLabel(url))
        saveDescriptor(url, stored.sourceId, stored.copy(pending = null), origin)
    }

    fun remove(url: String, sourceId: String? = null) {
        ownPairs.remove(url.trim())
        unboxed.remove(url.trim())
        val editor = prefs.edit().remove(urlKey(url))
        sourceId?.let { editor.remove(sourceIdKey(it)) }
        editor.apply()
        origins.edit().remove(urlKey(url)).apply()
    }

    private fun read(key: String): BroadcastDescriptorDto? {
        val json = prefs.getString(key, null) ?: return null
        val stored = runCatching { gson.fromJson(json, BroadcastDescriptorDto::class.java) }.getOrNull() ?: return null
        if (holdsClearSecret(stored)) {
            // A descriptor of an older build: box it now, or write it without its keys when the box cannot be made.
            prefs.edit().putString(key, gson.toJson(protect(stored) ?: withoutSecrets(stored))).apply()
            return stored
        }
        return open(stored)
    }

    private fun holdsClearSecret(dto: BroadcastDescriptorDto): Boolean =
        dto.endpoints.orEmpty().any { it?.seal?.let { seal -> seal.key != null || seal.pin != null } == true }

    /** [dto] with every clear key and pin boxed and read back, or null when one of them could not be. */
    private fun protect(dto: BroadcastDescriptorDto): BroadcastDescriptorDto? {
        val endpoints = dto.endpoints ?: return dto
        val boxed = endpoints.map { endpoint ->
            val seal = endpoint?.seal
            if (seal == null || (seal.key == null && seal.pin == null)) return@map endpoint
            val box = lock(Secrets(seal.key, seal.pin)) ?: return null
            endpoint.copy(seal = seal.copy(key = null, pin = null, box = box))
        }
        return dto.copy(endpoints = boxed)
    }

    private fun open(dto: BroadcastDescriptorDto): BroadcastDescriptorDto {
        val endpoints = dto.endpoints ?: return dto
        var unopened = 0
        val opened = endpoints.map { endpoint ->
            val seal = endpoint?.seal
            val box = seal?.box ?: return@map endpoint
            val secrets = unlock(box)
            if (secrets == null) unopened++
            endpoint.copy(seal = seal.copy(key = secrets?.key, pin = secrets?.pin, box = null))
        }
        if (unopened > 0) Timber.w("BroadcastDescriptorStore: %d saved endpoint secret(s) could not be opened", unopened)
        return dto.copy(endpoints = opened)
    }

    private fun withoutSecrets(dto: BroadcastDescriptorDto): BroadcastDescriptorDto = dto.copy(
        endpoints = dto.endpoints?.map { endpoint ->
            endpoint?.seal?.let { endpoint.copy(seal = it.copy(key = null, pin = null, box = null)) } ?: endpoint
        },
    )

    private fun lock(secrets: Secrets): String? {
        val plain = gson.toJson(secrets)
        val box = runCatching {
            val sealed = cipher.encrypt(plain.toByteArray(Charsets.UTF_8))
            BASE64.encodeToString(sealed.iv) + BOX_SEPARATOR + BASE64.encodeToString(sealed.ciphertext)
        }.getOrNull()
        // A box that cannot be opened again is never written in place of the clear keys.
        return box?.takeIf { unlock(it) == secrets }
    }

    private fun unlock(box: String): Secrets? = runCatching {
        val iv = BASE64_DECODER.decode(box.substringBefore(BOX_SEPARATOR))
        val ciphertext = BASE64_DECODER.decode(box.substringAfter(BOX_SEPARATOR))
        val plain = cipher.decrypt(ciphertext, iv)
        try { gson.fromJson(String(plain, Charsets.UTF_8), Secrets::class.java) } finally { plain.fill(0) }
    }.onFailure {
        // The box holds keys, so only the class is logged.
        Timber.w("BroadcastDescriptorStore: a saved endpoint box did not open - %s", it.javaClass.simpleName)
    }.getOrNull()?.takeIf { it.key != null || it.pin != null }

    private data class Secrets(val key: String?, val pin: String?) {
        override fun toString(): String = "Secrets(key=${key?.let { "***" }}, pin=${pin?.let { "***" }})"
    }

    private fun urlKey(url: String) = "url_${url.trim()}"
    private fun sourceIdKey(sourceId: String) = "sid_${sourceId.trim()}"

    private companion object {
        const val PREFS_NAME = "broadcast_descriptors"
        const val ORIGINS_NAME = "broadcast_descriptor_origins"
        const val BOX_SEPARATOR = ':'
        val BASE64: Base64.Encoder = Base64.getEncoder()
        val BASE64_DECODER: Base64.Decoder = Base64.getDecoder()
    }
}
