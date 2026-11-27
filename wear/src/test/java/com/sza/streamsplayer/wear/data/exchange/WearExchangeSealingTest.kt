package com.sza.streamsplayer.wear.data.exchange

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.sza.streamsplayer.data.exchange.directory.DeviceExchangeBroadcastRecord
import com.sza.streamsplayer.data.exchange.directory.DeviceExchangeDeviceRecord
import com.sza.streamsplayer.data.exchange.directory.DirectorySnapshot
import com.sza.streamsplayer.data.exchange.directory.SealedDirectoryOpener
import com.sza.streamsplayer.data.security.e2e.E2eBroadcastSeals
import com.sza.streamsplayer.data.security.e2e.E2eDeviceKey
import com.sza.streamsplayer.data.security.e2e.E2eOpenResult
import com.sza.streamsplayer.data.security.e2e.E2eRecipient
import com.sza.streamsplayer.data.security.e2e.E2eSealedBox
import com.sza.streamsplayer.data.security.e2e.E2eSelf
import com.sza.streamsplayer.domain.model.ExchangeSealIssue
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * S0032 scope 7, the watch's sealing: the watch opens a sealed broadcast with the key its encrypted store keeps
 * (item DF), its [WearExchangeE2eTrust] keeps the first-seen sender key and drops a removed device's key (items DG,
 * DH), and [WearExchangeE2e] seals for the trusted devices of the account and for nobody without a key of its own.
 */
class WearExchangeSealingTest {

    private val preferences = WatchExchangeTestPreferences()
    private val cipher = WatchExchangeTestCipher()
    private val store = EncryptedWearExchangeE2eStore(preferences.prefs, cipher)
    private val phone = E2eSelf(PHONE, E2eDeviceKey.generate())

    private fun opener(over: WearExchangeE2eStore = store) = SealedDirectoryOpener(over, WearExchangeE2eTrust(over))

    private fun device(id: String, kem: String?) = DeviceExchangeDeviceRecord(
        deviceId = id, deviceName = id, product = "streamsplayer-android", productVersion = null,
        platform = "android", roles = listOf("broadcaster"), presence = "online",
        updatedAtMs = 0, writtenAtMs = 0, ttlSeconds = 1800,
        capabilities = if (kem != null) listOf(DeviceExchangeDeviceRecord.CAPABILITY_E2E_V1) else emptyList(),
        e2eKem = kem,
    )

    private fun descriptor() = JsonObject().apply {
        addProperty("schemaVersion", 1)
        addProperty("url", "https://exchange.example:443/v2/b/$BROADCAST/stream")
        add("endpoints", JsonParser.parseString(
            """[{"url":"https://exchange.example:443/v2/b/$BROADCAST/stream","transport":"RELAY",
               "mode":"AUDIO_ONLY","seal":{"v":1}}]""",
        ))
    }

    private fun sealedFor(watchKey: ByteArray, from: E2eSelf = phone) = DeviceExchangeBroadcastRecord(
        broadcastId = BROADCAST, deviceId = from.deviceId, title = "t", mode = "AUDIO_ONLY", startedAtMs = 1L,
        updatedAtMs = 1L, descriptorJson = descriptor().toString(), writtenAtMs = 1L, ttlSeconds = 1800,
        sealed = E2eSealedBox.seal(
            JsonObject().apply { addProperty(E2eBroadcastSeals.KEY_RELAY_KEY, RELAY_KEY) },
            E2eSealedBox.broadcastContext(BROADCAST),
            from,
            listOf(E2eRecipient(WATCH, watchKey)),
        ).toString(),
    )

    private fun snapshot(record: DeviceExchangeBroadcastRecord, vararg devices: DeviceExchangeDeviceRecord) =
        DirectorySnapshot(1, devices.toList(), emptyList(), listOf(record))

    private fun relayKey(record: DeviceExchangeBroadcastRecord): String? =
        JsonParser.parseString(record.descriptorJson).asJsonObject.getAsJsonArray("endpoints")
            .single().asJsonObject.getAsJsonObject("seal")?.get("key")?.asString

    @Test
    fun `the watch opens a sealed broadcast with the key its encrypted store keeps, also after reopening`() = runTest {
        val watchKey = store.keyFor(WATCH)!!
        val record = sealedFor(watchKey.publicKey)
        val listed = arrayOf(device(WATCH, watchKey.kem), device(PHONE, phone.key.kem))

        val opened = opener().open(WATCH, snapshot(record, *listed)).broadcasts.single()
        assertNull(opened.sealIssue)
        assertEquals(RELAY_KEY, relayKey(opened))
        assertEquals(phone.key.kem, store.trusted(WATCH)[PHONE])

        val reopened = EncryptedWearExchangeE2eStore(preferences.prefs, cipher)
        val again = opener(reopened).open(WATCH, snapshot(record, *listed)).broadcasts.single()
        assertEquals(RELAY_KEY, relayKey(again))
        assertFalse("the opened key is never written to the watch's preferences", preferences.values.toString().contains(RELAY_KEY))
    }

    @Test
    fun `a replaced phone key is sealed-failed and the watch keeps the first-seen key`() = runTest {
        val watchKey = store.keyFor(WATCH)!!
        opener().open(WATCH, snapshot(sealedFor(watchKey.publicKey), device(WATCH, watchKey.kem), device(PHONE, phone.key.kem)))
        val impostor = E2eSelf(PHONE, E2eDeviceKey.generate())

        val shown = opener().open(
            WATCH,
            snapshot(sealedFor(watchKey.publicKey, impostor), device(WATCH, watchKey.kem), device(PHONE, impostor.key.kem)),
        ).broadcasts.single()

        assertEquals(ExchangeSealIssue.SEALED_FAILED, shown.sealIssue)
        assertNull(relayKey(shown))
        assertEquals(phone.key.kem, store.trusted(WATCH)[PHONE])
    }

    @Test
    fun `a watch with no key of its own lists the broadcast as e2e-missing and seals for nobody`() = runTest {
        val record = sealedFor(E2eDeviceKey.generate().publicKey)

        val shown = opener().open(WATCH, snapshot(record, device(WATCH, null), device(PHONE, phone.key.kem))).broadcasts.single()
        val sealing = WearExchangeE2e(store).sealing(WATCH, listOf(device(WATCH, null), device(PHONE, phone.key.kem)))

        assertEquals(ExchangeSealIssue.E2E_MISSING, shown.sealIssue)
        assertNull(relayKey(shown))
        assertNull(sealing.self)
        assertTrue(sealing.recipients.isEmpty())
    }

    @Test
    fun `the watch seals for the trusted phone and the phone opens the watch's box`() = runTest {
        val watchKey = store.keyFor(WATCH)!!
        val sealing = WearExchangeE2e(store).sealing(WATCH, listOf(device(WATCH, watchKey.kem), device(PHONE, phone.key.kem)))
        val self = requireNotNull(sealing.self) { "the watch holds a key of its own" }

        assertEquals(listOf(PHONE), sealing.recipients.map { it.deviceId })
        val box = E2eSealedBox.seal(
            JsonObject().apply { addProperty(E2eBroadcastSeals.KEY_RELAY_KEY, RELAY_KEY) },
            E2eSealedBox.broadcastContext(BROADCAST),
            self,
            sealing.recipients,
        )
        val onPhone = E2eSealedBox.open(box, E2eSealedBox.broadcastContext(BROADCAST), phone) { from, key ->
            from == WATCH && key.contentEquals(watchKey.publicKey)
        }
        assertTrue(onPhone is E2eOpenResult.Opened)
        assertEquals(RELAY_KEY, (onPhone as E2eOpenResult.Opened).payload.get(E2eBroadcastSeals.KEY_RELAY_KEY).asString)
        assertTrue("the watch's own check trusts the phone's listed key", sealing.trusts(PHONE, phone.key.publicKey))
    }

    @Test
    fun `a phone that left the account leaves the watch's trust and its recipients`() = runTest {
        val watchKey = store.keyFor(WATCH)!!
        val e2e = WearExchangeE2e(store)
        e2e.sealing(WATCH, listOf(device(WATCH, watchKey.kem), device(PHONE, phone.key.kem)))
        assertTrue(store.trusted(WATCH).containsKey(PHONE))

        val after = e2e.sealing(WATCH, listOf(device(WATCH, watchKey.kem)))

        assertTrue(after.recipients.isEmpty())
        assertFalse(store.trusted(WATCH).containsKey(PHONE))
        assertFalse(after.trusts(PHONE, phone.key.publicKey))
    }

    private companion object {
        const val WATCH = "watch-b"
        const val PHONE = "phone-a"
        const val BROADCAST = "b-0123456789abcdef0123456789abcdef"
        const val RELAY_KEY = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8"
    }
}
