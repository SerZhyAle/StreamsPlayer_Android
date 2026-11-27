package com.sza.streamsplayer.wear.data.exchange

import android.content.Context
import com.google.gson.Gson
import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorDto
import com.sza.streamsplayer.data.exchange.BroadcastDescriptorOrigin
import com.sza.streamsplayer.data.exchange.security.AndroidKeyStoreCipher
import com.sza.streamsplayer.wear.domain.model.WearBroadcastPass
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

/** The donor broadcast-pass store's encrypted descriptor path; account credentials never enter it. */
@Singleton
class WearBroadcastDescriptorStore @Inject constructor(
    @ApplicationContext context: Context,
    private val cipher: AndroidKeyStoreCipher,
) {
    private val prefs = context.getSharedPreferences("watch_broadcast_descriptors", Context.MODE_PRIVATE)
    private val gson = Gson()

    /**
     * S0098: [pass] is the pair a protected broadcast answers with (LIVE-BROADCAST item P), kept beside it. [origin] is
     * where the broadcast came from, named on its open line; a label, not a secret, so it is kept in clear.
     */
    suspend fun save(
        url: String,
        descriptor: BroadcastDescriptorDto,
        pass: WearBroadcastPass? = null,
        origin: BroadcastDescriptorOrigin = BroadcastDescriptorOrigin.UNRECORDED,
    ): Boolean =
        withContext(Dispatchers.IO) {
            val editor = prefs.edit()
            put(editor, key(url), gson.toJson(descriptor.copy(credentials = null)))
            if (pass == null) editor.remove(key(url) + PASS).remove(key(url) + PASS + IV)
            else put(editor, key(url) + PASS, gson.toJson(pass))
            if (origin == BroadcastDescriptorOrigin.UNRECORDED) editor.remove(key(url) + ORIGIN)
            else editor.putString(key(url) + ORIGIN, origin.label)
            editor.commit()
        }

    /** The label of where [url]'s broadcast came from, or null when the build that saved it kept none. */
    suspend fun originLabel(url: String): String? = withContext(Dispatchers.IO) {
        prefs.getString(key(url) + ORIGIN, null)
    }

    suspend fun get(url: String): BroadcastDescriptorDto? = withContext(Dispatchers.IO) {
        read(key(url))?.let { gson.fromJson(it, BroadcastDescriptorDto::class.java) }
    }

    /** S0098: the pass handed over with [url]'s broadcast, or null when it came without one. */
    suspend fun pass(url: String): WearBroadcastPass? = withContext(Dispatchers.IO) {
        read(key(url) + PASS)?.let { gson.fromJson(it, WearBroadcastPass::class.java) }
    }

    private fun put(editor: android.content.SharedPreferences.Editor, name: String, text: String) {
        val clear = text.toByteArray(Charsets.UTF_8)
        try {
            val encrypted = cipher.encrypt(clear)
            editor.putString(name, Base64.getEncoder().encodeToString(encrypted.ciphertext))
                .putString(name + IV, Base64.getEncoder().encodeToString(encrypted.iv))
        } finally { clear.fill(0) }
    }

    private fun read(name: String): String? {
        val encrypted = prefs.getString(name, null) ?: return null
        return try {
            val iv = prefs.getString(name + IV, null) ?: throw IOException("Missing broadcast key data")
            val clear = cipher.decrypt(Base64.getDecoder().decode(encrypted), Base64.getDecoder().decode(iv))
            try { String(clear, Charsets.UTF_8) } finally { clear.fill(0) }
        } catch (_: Exception) { throw IOException("Stored watch broadcast is unavailable") }
    }

    private fun key(url: String) = MessageDigest.getInstance("SHA-256").digest(url.trim().toByteArray())
        .joinToString("") { "%02x".format(it) }

    private companion object {
        const val IV = "/iv"
        const val PASS = "/pass"
        const val ORIGIN = "/origin"
    }
}
