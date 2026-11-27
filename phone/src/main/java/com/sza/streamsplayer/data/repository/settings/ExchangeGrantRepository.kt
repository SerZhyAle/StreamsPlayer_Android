package com.sza.streamsplayer.data.repository.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.gson.JsonArray
import com.google.gson.JsonParser
import com.sza.streamsplayer.data.exchange.publish.BroadcastGuestKeeper
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The guests kept for each broadcast source (contract DEVICE-EXCHANGE item BD), in the preferences DataStore: their
 * logins only, since a broadcast grant's pair is made again at every `broadcast-start` and never leaves memory.
 *
 * Ported from FastMediaSorter with its broadcast half only; the resource grants and links of its other half belong
 * to the resource role, which this product does not declare.
 */
@Singleton
class ExchangeGrantRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) : BroadcastGuestKeeper {

    override suspend fun broadcastGuests(sourceKey: String): List<String> =
        decodeLogins(dataStore.data.first()[guestsKey(sourceKey)])

    suspend fun keepBroadcastGuest(sourceKey: String, guest: String) {
        dataStore.edit { prefs ->
            val kept = decodeLogins(prefs[guestsKey(sourceKey)])
            if (guest !in kept) prefs[guestsKey(sourceKey)] = encodeLogins(kept + guest)
        }
    }

    suspend fun forgetBroadcastGuest(sourceKey: String, guest: String) {
        dataStore.edit { prefs ->
            val kept = decodeLogins(prefs[guestsKey(sourceKey)]).filterNot { it == guest }
            if (kept.isEmpty()) {
                prefs.remove(guestsKey(sourceKey))
            } else {
                prefs[guestsKey(sourceKey)] = encodeLogins(kept)
            }
        }
    }

    private fun guestsKey(sourceKey: String): Preferences.Key<String> =
        stringPreferencesKey(BROADCAST_GUESTS_PREFIX + sourceKey)

    private fun encodeLogins(logins: List<String>): String = JsonArray().apply { logins.forEach { add(it) } }.toString()

    private fun decodeLogins(raw: String?): List<String> {
        val array = raw?.let { runCatching { JsonParser.parseString(it) }.getOrNull() } as? JsonArray
        return array?.mapNotNull { it.takeIf { e -> e.isJsonPrimitive && e.asJsonPrimitive.isString }?.asString }
            .orEmpty()
    }

    private companion object {
        const val BROADCAST_GUESTS_PREFIX = "exchange_broadcast_guests_"
    }
}
