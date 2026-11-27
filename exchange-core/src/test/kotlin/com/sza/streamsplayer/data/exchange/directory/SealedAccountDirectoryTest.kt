package com.sza.streamsplayer.data.exchange.directory

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.sza.streamsplayer.data.exchange.DeviceExchangeAccountEntry
import com.sza.streamsplayer.data.exchange.session.DeviceExchangeE2eKeyStore
import com.sza.streamsplayer.data.security.e2e.E2eBroadcastSeals
import com.sza.streamsplayer.data.security.e2e.E2eDeviceKey
import com.sza.streamsplayer.data.security.e2e.E2eRecipient
import com.sza.streamsplayer.data.security.e2e.E2eSealedBox
import com.sza.streamsplayer.data.security.e2e.E2eSelf
import com.sza.streamsplayer.domain.model.ExchangeSealIssue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * S0032 scope 7: the shared directory observation with the real [SealedDirectoryOpener] in it, so a sealed
 * broadcast is opened - or marked - before any screen of the phone or the watch reads the state.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SealedAccountDirectoryTest {

    private class MemoryKeys(private val keys: MutableMap<String, E2eDeviceKey>) : DeviceExchangeE2eKeyStore {
        override suspend fun keyFor(deviceId: String): E2eDeviceKey = keys.getOrPut(deviceId) { E2eDeviceKey.generate() }
        override suspend fun existing(deviceId: String): E2eDeviceKey? = keys[deviceId]
        override suspend fun forget(deviceId: String) {
            keys.remove(deviceId)
        }
    }

    private class MemoryTrust : ExchangeE2eTrust {
        val devices = mutableMapOf<String, MutableMap<String, String>>()
        private val grants = mutableMapOf<String, MutableMap<String, String>>()

        override suspend fun trusted(ownDeviceId: String): Map<String, String> = devices[ownDeviceId].orEmpty().toMap()

        override suspend fun learn(ownDeviceId: String, firstSeen: Map<String, String>) {
            val held = devices.getOrPut(ownDeviceId) { mutableMapOf() }
            firstSeen.forEach { (id, kem) -> held.putIfAbsent(id, kem) }
        }

        override suspend fun retain(ownDeviceId: String, listed: Set<String>) {
            devices[ownDeviceId]?.keys?.retainAll(listed)
        }

        override suspend fun grantSenders(ownDeviceId: String): Map<String, String> = grants[ownDeviceId].orEmpty().toMap()

        override suspend fun learnGrantSenders(ownDeviceId: String, firstSeen: Map<String, String>) {
            val held = grants.getOrPut(ownDeviceId) { mutableMapOf() }
            firstSeen.forEach { (id, kem) -> held.putIfAbsent(id, kem) }
        }
    }

    private class FakeSource : DirectorySource {
        val updates = Channel<DirectoryUpdate>(Channel.UNLIMITED)

        override fun observe(): Flow<DirectoryUpdate> = flow { for (item in updates) emit(item) }

        override suspend fun requestList(): Boolean = true
    }

    private val sender = E2eSelf(SENDER, E2eDeviceKey.generate())
    private val receiverKey = E2eDeviceKey.generate()

    private inner class Rig(testScope: TestScope, ownKey: E2eDeviceKey? = receiverKey) {
        val trust = MemoryTrust()
        val sources = mutableListOf<FakeSource>()
        val directory = AccountBroadcastDirectory(
            entry = MutableStateFlow(DeviceExchangeAccountEntry("exchange.example", 443, "owner", RECEIVER, entryId = "entry-1")),
            signInReason = MutableStateFlow(null),
            sourceFactory = { FakeSource().also(sources::add) },
            scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScope.testScheduler)),
            clock = { 1_000L },
            answerTimeoutMs = 10_000L,
            opener = SealedDirectoryOpener(
                MemoryKeys(ownKey?.let { mutableMapOf(RECEIVER to it) } ?: mutableMapOf()),
                trust,
            ),
        )

        fun deliver(vararg broadcasts: DeviceExchangeBroadcastRecord, devices: List<DeviceExchangeDeviceRecord>) {
            sources.last().updates.trySend(
                DirectoryUpdate.Snapshot(DirectorySnapshot(1, devices, emptyList(), broadcasts.toList())),
            )
        }

        fun shown(): DeviceExchangeBroadcastRecord = directory.state.value.directory!!.broadcasts.single()
    }

    private fun device(id: String, kem: String?) = DeviceExchangeDeviceRecord(
        deviceId = id, deviceName = id, product = "streamsplayer-android", productVersion = null,
        platform = "android", roles = listOf("broadcaster"), presence = "online",
        updatedAtMs = 0, writtenAtMs = 0, ttlSeconds = 1800,
        capabilities = if (kem != null) listOf(DeviceExchangeDeviceRecord.CAPABILITY_E2E_V1) else emptyList(),
        e2eKem = kem,
    )

    private fun descriptor() = JsonObject().apply {
        addProperty("schemaVersion", 1)
        addProperty("url", "https://exchange.example:443/v2/b/$BROADCAST_ID/stream")
        add("endpoints", JsonParser.parseString(
            """[{"url":"https://exchange.example:443/v2/b/$BROADCAST_ID/stream","transport":"RELAY",
               "mode":"AUDIO_ONLY","seal":{"v":1}}]""",
        ))
    }

    private fun sealedRecord(from: E2eSelf = sender, to: ByteArray = receiverKey.publicKey) = DeviceExchangeBroadcastRecord(
        broadcastId = BROADCAST_ID, deviceId = from.deviceId, title = "t", mode = "AUDIO_ONLY", startedAtMs = 1L,
        updatedAtMs = 1L, descriptorJson = descriptor().toString(), writtenAtMs = 1L, ttlSeconds = 1800,
        sealed = E2eSealedBox.seal(
            JsonObject().apply { addProperty(E2eBroadcastSeals.KEY_RELAY_KEY, RELAY_KEY) },
            E2eSealedBox.broadcastContext(BROADCAST_ID),
            from,
            listOf(E2eRecipient(RECEIVER, to)),
        ).toString(),
    )

    private fun relayKey(record: DeviceExchangeBroadcastRecord): String? =
        JsonParser.parseString(record.descriptorJson).asJsonObject.getAsJsonArray("endpoints")
            .single().asJsonObject.getAsJsonObject("seal")?.get("key")?.asString

    private val listed get() = listOf(device(RECEIVER, receiverKey.kem), device(SENDER, sender.key.kem))

    @Test
    fun `a sealed broadcast of a listed own device is opened before the state shows it`() = runTest {
        val rig = Rig(this)
        rig.directory.acquire()
        rig.deliver(sealedRecord(), devices = listed)

        val shown = rig.shown()
        assertNull(shown.sealIssue)
        assertEquals(RELAY_KEY, relayKey(shown))
        assertEquals(sender.key.kem, rig.trust.devices[RECEIVER]?.get(SENDER))
    }

    @Test
    fun `a device without a key of its own lists the broadcast as e2e-missing with no key`() = runTest {
        val rig = Rig(this, ownKey = null)
        rig.directory.acquire()
        rig.deliver(sealedRecord(), devices = listed)

        val shown = rig.shown()
        assertEquals(ExchangeSealIssue.E2E_MISSING, shown.sealIssue)
        assertNull(relayKey(shown))
    }

    @Test
    fun `a replaced sender key is never trusted over the first-seen one`() = runTest {
        val rig = Rig(this)
        rig.directory.acquire()
        rig.deliver(sealedRecord(), devices = listed)
        val impostor = E2eSelf(SENDER, E2eDeviceKey.generate())

        rig.deliver(sealedRecord(from = impostor), devices = listOf(device(RECEIVER, receiverKey.kem), device(SENDER, impostor.key.kem)))

        val shown = rig.shown()
        assertEquals(ExchangeSealIssue.SEALED_FAILED, shown.sealIssue)
        assertNull(relayKey(shown))
        assertEquals(sender.key.kem, rig.trust.devices[RECEIVER]?.get(SENDER))
    }

    @Test
    fun `a device missing from the whole list loses its trusted key`() = runTest {
        val rig = Rig(this)
        rig.directory.acquire()
        rig.deliver(sealedRecord(), devices = listed)
        assertTrue(rig.trust.devices[RECEIVER]!!.containsKey(SENDER))

        rig.deliver(devices = listOf(device(RECEIVER, receiverKey.kem)))

        assertFalse(rig.trust.devices[RECEIVER]!!.containsKey(SENDER))
    }

    @Test
    fun `an unsealed record of an older family build is listed as delivered and carries no key`() = runTest {
        val rig = Rig(this)
        rig.directory.acquire()
        rig.deliver(sealedRecord().copy(sealed = null), devices = listOf(device(RECEIVER, receiverKey.kem), device(SENDER, null)))

        val shown = rig.shown()
        assertNull(shown.sealIssue)
        assertNull(relayKey(shown))
    }

    private companion object {
        const val RECEIVER = "watch-b"
        const val SENDER = "phone-a"
        const val BROADCAST_ID = "b-0123456789abcdef0123456789abcdef"
        const val RELAY_KEY = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8"
    }
}
