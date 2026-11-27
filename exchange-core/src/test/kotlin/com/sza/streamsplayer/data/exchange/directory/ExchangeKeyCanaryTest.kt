package com.sza.streamsplayer.data.exchange.directory

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorDto
import com.sza.streamsplayer.data.exchange.ExchangeLog
import com.sza.streamsplayer.data.exchange.publish.ExchangeRelayKeys
import com.sza.streamsplayer.data.exchange.session.DeviceExchangeE2eKeyStore
import com.sza.streamsplayer.data.security.e2e.E2eBroadcastSeals
import com.sza.streamsplayer.data.security.e2e.E2eBytes
import com.sza.streamsplayer.data.security.e2e.E2eDeviceKey
import com.sza.streamsplayer.data.security.e2e.E2eRecipient
import com.sza.streamsplayer.data.security.e2e.E2eSealedBox
import com.sza.streamsplayer.data.security.e2e.E2eSelf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

/**
 * S0032 scope 7, the S0016 canary extended to keys: a real relay group key, a real epoch key and a tunnel pin go
 * through the sealing and the opening of a directory, and none of them reaches a log line, an exception message or
 * the string form of a record, a descriptor or an epoch ring.
 */
class ExchangeKeyCanaryTest {

    private val captured = mutableListOf<String>()

    @Before
    fun capture() {
        ExchangeLog.sink = { _, cause, message ->
            captured += message
            cause?.message?.let(captured::add)
        }
    }

    @After
    fun release() {
        ExchangeLog.sink = null
    }

    private val sender = E2eSelf("phone-a", E2eDeviceKey.generate())
    private val receiver = E2eSelf("watch-b", E2eDeviceKey.generate())

    private class OneKey(private val self: E2eSelf) : DeviceExchangeE2eKeyStore {
        override suspend fun keyFor(deviceId: String): E2eDeviceKey? = existing(deviceId)
        override suspend fun existing(deviceId: String): E2eDeviceKey? = self.key.takeIf { deviceId == self.deviceId }
        override suspend fun forget(deviceId: String) = Unit
    }

    private class TrustAll(private val keys: Map<String, String>) : ExchangeE2eTrust {
        override suspend fun trusted(ownDeviceId: String) = keys
        override suspend fun learn(ownDeviceId: String, firstSeen: Map<String, String>) = Unit
        override suspend fun retain(ownDeviceId: String, listed: Set<String>) = Unit
        override suspend fun grantSenders(ownDeviceId: String) = emptyMap<String, String>()
        override suspend fun learnGrantSenders(ownDeviceId: String, firstSeen: Map<String, String>) = Unit
    }

    @Test
    fun `no real relay key, epoch key or tunnel pin is printed on the way through the directory`() = runBlocking {
        val relayKeys = ExchangeRelayKeys().apply { begin(BROADCAST_ID) }
        val groupKey = E2eBytes.b64url(requireNotNull(relayKeys.ownKey(BROADCAST_ID)))
        val ring = requireNotNull(relayKeys.newEpoch(BROADCAST_ID))
        val epochKey = E2eBytes.b64url(ring.epochKey)
        val epochHex = E2eBytes.hex(ring.epochKey)
        val pin = "SHA256:" + E2eBytes.b64url(E2eDeviceKey.generate().publicKey.copyOf(32))
        val canaries = listOf(groupKey, epochKey, epochHex, pin, E2eBytes.hex(E2eBytes.fromB64url(groupKey)))

        val record = DeviceExchangeBroadcastRecord(
            broadcastId = BROADCAST_ID, deviceId = sender.deviceId, title = "t", mode = "AUDIO_ONLY",
            startedAtMs = 1L, updatedAtMs = 1L, descriptorJson = descriptor().toString(), writtenAtMs = 1L,
            ttlSeconds = 1800,
            sealed = E2eSealedBox.seal(
                JsonObject().apply {
                    addProperty(E2eBroadcastSeals.KEY_RELAY_KEY, groupKey)
                    addProperty(E2eBroadcastSeals.KEY_TUNNEL_PIN, pin)
                },
                E2eSealedBox.broadcastContext(BROADCAST_ID),
                sender,
                listOf(E2eRecipient(receiver.deviceId, receiver.key.publicKey)),
            ).toString(),
        )
        val snapshot = DirectorySnapshot(1, emptyList(), emptyList(), listOf(record))
        val opened = SealedDirectoryOpener(OneKey(receiver), TrustAll(mapOf(sender.deviceId to sender.key.kem)))
            .open(receiver.deviceId, snapshot)
        val shown = opened.broadcasts.single()
        val dto = Gson().fromJson(shown.descriptorJson, BroadcastDescriptorDto::class.java)

        // The keys did open: the canary would prove nothing about a record that stayed keyless.
        assertEquals(groupKey, dto.endpoints?.first { it.transport == "RELAY" }?.seal?.key)
        assertEquals(pin, dto.endpoints?.first { it.transport == "TUNNEL" }?.seal?.pin)

        val printed = captured + listOf(
            shown.toString(), record.toString(), opened.toString(), dto.toString(), ring.toString(),
            dto.endpoints.orEmpty().joinToString(), dto.endpoints.orEmpty().mapNotNull { it.seal }.joinToString(),
        )
        for (line in printed) {
            for (canary in canaries) assertFalse("a key reached: $line", line.contains(canary))
        }
    }

    private fun descriptor() = JsonObject().apply {
        addProperty("schemaVersion", 1)
        addProperty("url", "https://exchange.example:443/v2/b/$BROADCAST_ID/stream")
        add("endpoints", JsonParser.parseString(
            """[{"url":"https://exchange.example:443/v2/b/$BROADCAST_ID/stream","transport":"RELAY",
               "mode":"AUDIO_ONLY","seal":{"v":1}},
              {"url":"fmsx://exchange.example:443/b/$BROADCAST_ID/http","transport":"TUNNEL","mode":"AUDIO_ONLY",
               "inner":"http://192.0.2.1:8080/live-audio.aac","seal":{"v":1}}]""",
        ))
    }

    private companion object {
        const val BROADCAST_ID = "b-0123456789abcdef0123456789abcdef"
    }
}
