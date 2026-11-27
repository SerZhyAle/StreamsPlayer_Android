package com.sza.streamsplayer.data.repository.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.sza.streamsplayer.data.exchange.security.KeyCipher
import com.sza.streamsplayer.domain.repository.BroadcastLinkPasswordStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The custom link password, encrypted with the Keystore-backed [KeyCipher] in the same backup-excluded
 * preferences DataStore as [KeystoreBroadcastPasswordStore]. A restored copy decrypts to nothing, so the mode
 * travels in the backup while the password has to be typed again.
 */
@Singleton
class KeystoreBroadcastLinkPasswordStore internal constructor(
    private val dataStore: DataStore<Preferences>,
    private val encrypt: (String) -> String?,
    private val decrypt: (String?) -> String?,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : BroadcastLinkPasswordStore {

    // The Keystore has no JVM implementation, so the cipher is a seam only a unit test replaces.
    // The dispatcher is defaulted here for the same reason as in [KeystoreDeviceExchangeE2eKeyStore]:
    // this tree has no IoDispatcher qualifier to inject it with.
    @Inject
    constructor(
        dataStore: DataStore<Preferences>,
        cipher: KeyCipher,
    ) : this(
        dataStore,
        { clear ->
            kotlin.runCatching {
                val sealed = cipher.encrypt(clear.toByteArray(Charsets.UTF_8))
                Base64.getEncoder().encodeToString(sealed.iv) + ":" +
                    Base64.getEncoder().encodeToString(sealed.ciphertext)
            }.getOrNull()
        },
        { sealed ->
            sealed?.let { value ->
                kotlin.runCatching {
                    val parts = value.split(':', limit = 2)
                    String(
                        cipher.decrypt(
                            Base64.getDecoder().decode(parts[1]),
                            Base64.getDecoder().decode(parts[0]),
                        ),
                        Charsets.UTF_8,
                    )
                }.getOrNull()
            }
        },
    )

    private class Held(val value: String?)

    @Volatile
    private var cache: Held? = null

    override suspend fun get(): String? {
        cache?.let { return it.value }
        val password = withContext(ioDispatcher) {
            dataStore.data.first()[KEY]?.let(decrypt)?.takeUnless(String::isEmpty)
        }
        cache = Held(password)
        return password
    }

    override suspend fun put(password: String): Boolean {
        val encrypted = encrypt(password)?.takeUnless(String::isEmpty) ?: return false
        dataStore.edit { prefs -> prefs[KEY] = encrypted }
        cache = Held(password)
        return true
    }

    override suspend fun clear() {
        dataStore.edit { prefs -> prefs.remove(KEY) }
        cache = Held(null)
    }

    private companion object {
        val KEY = stringPreferencesKey("broadcast_link_password")
    }
}
