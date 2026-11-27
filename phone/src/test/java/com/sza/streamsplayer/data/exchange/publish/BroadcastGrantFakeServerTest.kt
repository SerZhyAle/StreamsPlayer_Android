package com.sza.streamsplayer.data.exchange.publish

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.sza.streamsplayer.broadcast.BroadcastMode
import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorSerializer
import com.sza.streamsplayer.data.broadcast.BroadcastEndpointDto
import com.sza.streamsplayer.data.broadcast.auth.BroadcastCredentialRegistry
import com.sza.streamsplayer.data.broadcast.auth.BroadcastLinkChoice
import com.sza.streamsplayer.data.exchange.BroadcastTunnelIdentity
import com.sza.streamsplayer.data.exchange.BroadcastTunnelIdentityProvider
import com.sza.streamsplayer.data.exchange.DeviceExchangeAccountEntry
import com.sza.streamsplayer.data.exchange.DeviceExchangeEnvelope
import com.sza.streamsplayer.data.exchange.DeviceExchangeFrameCodec
import com.sza.streamsplayer.data.exchange.ExchangeAccountEntry
import com.sza.streamsplayer.data.exchange.ExchangeAccountState
import com.sza.streamsplayer.data.exchange.ExchangeConnection
import com.sza.streamsplayer.data.exchange.ExchangeConnector
import com.sza.streamsplayer.data.exchange.ExchangeTrust
import com.sza.streamsplayer.data.exchange.InMemoryDeviceExchangeE2eKeyStore
import com.sza.streamsplayer.data.exchange.InMemoryEntryStore
import com.sza.streamsplayer.data.exchange.InMemorySecretStore
import com.sza.streamsplayer.data.exchange.session.DeviceExchangeAccountClient
import com.sza.streamsplayer.data.exchange.session.DeviceExchangeControlStream
import com.sza.streamsplayer.data.security.e2e.E2eBroadcastSeals
import com.sza.streamsplayer.data.security.e2e.E2eDeviceKey
import com.sza.streamsplayer.data.security.e2e.E2eOpenResult
import com.sza.streamsplayer.data.security.e2e.E2eSealedBox
import com.sza.streamsplayer.data.security.e2e.E2eSelf
import com.sza.streamsplayer.domain.model.ExchangeBroadcastGrant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.DataInputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * S0159, the producer half of the guest grants of DEVICE-EXCHANGE items BD, DJ and DK against a fake server that
 * holds the member's grants and names the guest's devices the way the contract's server does.
 */
class BroadcastGrantFakeServerTest {

    private lateinit var server: FakeGrantServer
    private lateinit var controlStream: DeviceExchangeControlStream
    private lateinit var publisher: BroadcastExchangePublisher
    private lateinit var credentials: BroadcastCredentialRegistry
    private lateinit var grants: ExchangeBroadcastGrants

    private val guestPhone = E2eSelf("GUEST_PHONE", E2eDeviceKey.generate())
    private val guestTablet = E2eSelf("GUEST_TABLET", E2eDeviceKey.generate())

    @Before
    fun setUp() {
        server = FakeGrantServer().also { it.start() }
        val entry = DeviceExchangeAccountEntry(
            host = "127.0.0.1",
            port = server.port,
            login = "member",
            deviceId = OWN_DEVICE,
            pinnedCertificate = null,
        )
        val secrets = InMemorySecretStore()
        val entryStore = InMemoryEntryStore()
        val e2eKeys = InMemoryDeviceExchangeE2eKeyStore()
        runBlocking {
            secrets.save(entry, TOKEN)
            entryStore.saveAccountEntry(
                ExchangeAccountEntry(
                    endpoint = "127.0.0.1:${server.port}",
                    login = "member",
                    deviceId = OWN_DEVICE,
                    state = ExchangeAccountState.Connected,
                ),
            )
            e2eKeys.keyFor(OWN_DEVICE)
        }
        val client = DeviceExchangeAccountClient(
            object : ExchangeConnector {
                override fun connect(host: String, port: Int, trust: ExchangeTrust) =
                    ExchangeConnection(Socket(host, port), "SHA256:fakecert")
            },
            secrets,
        )
        controlStream = DeviceExchangeControlStream(client)
        credentials = BroadcastCredentialRegistry(Dispatchers.Unconfined)
        val relayKeys = ExchangeRelayKeys()
        grants = ExchangeBroadcastGrants(credentials, relayKeys)
        publisher = BroadcastExchangePublisher(
            controlStream = controlStream,
            accountClient = client,
            entryStore = entryStore,
            descriptorSerializer = BroadcastDescriptorSerializer(),
            relayKeys = relayKeys,
            tunnelIdentities = object : BroadcastTunnelIdentityProvider {
                override fun ensure(broadcastId: String): BroadcastTunnelIdentity? = null
                override fun current(broadcastId: String): BroadcastTunnelIdentity? = null
                override fun end() {}
            },
            e2eKeys = e2eKeys,
            credentials = credentials,
            grants = grants,
        )
        runBlocking { controlStream.setEntry(entry) }
    }

    @After
    fun tearDown() {
        runBlocking { publisher.endAndAwait() }
        controlStream.close()
        server.close()
    }

    private fun session() = BroadcastExchangePublisher.Session(
        mode = BroadcastMode.AUDIO_ONLY,
        title = "Grant test",
        sourceId = null,
        maxListeners = 0,
        localPort = 8768,
        localPath = "/live-audio.aac",
        lanEndpoint = {
            BroadcastEndpointDto(url = "http://192.168.1.97:8768/live-audio.aac", transport = "HTTP", mode = "AUDIO_ONLY")
        },
        tunnelPort = { null },
        linkChoice = BroadcastLinkChoice.Generated,
    )

    /** Publishes, gives the broadcast to `bob`, and returns the grant. */
    private suspend fun grantToBob(): ExchangeBroadcastGrant {
        publisher.start(session())
        withTimeoutOrNull(10_000) {
            while (publisher.state.value !is BroadcastExchangePublisher.PublishState.Published) delay(50)
        }
        assertTrue(publisher.state.value is BroadcastExchangePublisher.PublishState.Published)
        val grant = requireNotNull(grants.add(server.broadcastId(), "bob")) { "grant made" }
        publisher.resendGrants()
        return grant
    }

    private fun awaitEnvelope(type: String, match: (DeviceExchangeEnvelope) -> Boolean = { true }): DeviceExchangeEnvelope? {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            val next = server.received.poll(100, TimeUnit.MILLISECONDS) ?: continue
            if (next.type == type && match(next)) return next
        }
        return null
    }

    private suspend fun awaitState(grantId: String, state: ExchangeBroadcastGrant.State): Boolean =
        withTimeoutOrNull(10_000) {
            while (grants.grants.value.firstOrNull { it.grantId == grantId }?.state != state) delay(50)
            true
        } == true

    private fun open(box: JsonObject?, grantId: String, self: E2eSelf): JsonObject? =
        (E2eSealedBox.open(box, E2eSealedBox.grantContext(grantId), self) { _, _ -> true } as? E2eOpenResult.Opened)
            ?.payload

    @Test
    fun `an unlisted grant goes with the registering box, then with the replacing box for the guest's devices`() =
        runBlocking {
            server.guestDevices = listOf(guestPhone)
            val grant = grantToBob()

            val first = requireNotNull(awaitEnvelope(DeviceExchangeEnvelope.TYPE_GRANT)) { "first grant" }
            assertEquals(grant.grantId, first.string(DeviceExchangeEnvelope.KEY_GRANT_ID))
            assertEquals("bob", first.string(DeviceExchangeEnvelope.KEY_GUEST))
            assertEquals(server.broadcastId(), first.string("broadcastId"))
            assertTrue("registering box addresses nobody", E2eSealedBox.addressesNobody(first.obj("sealed")))

            val second = requireNotNull(
                awaitEnvelope(DeviceExchangeEnvelope.TYPE_GRANT) { !E2eSealedBox.addressesNobody(it.obj("sealed")) },
            )
            assertEquals(grant.grantId, second.string(DeviceExchangeEnvelope.KEY_GRANT_ID))
            val payload = requireNotNull(open(second.obj("sealed"), grant.grantId, guestPhone)) { "guest opens the box" }
            val pair = credentials.guestPair(grant.grantId)!!
            val sent = payload.getAsJsonObject(E2eBroadcastSeals.KEY_CREDENTIALS)
            assertEquals(pair.user, sent.get("user").asString)
            assertEquals(pair.password, sent.get("password").asString)
            assertTrue("relay key of the grant", payload.has(E2eBroadcastSeals.KEY_RELAY_KEY))
            assertTrue(awaitState(grant.grantId, ExchangeBroadcastGrant.State.GRANTED))
        }

    @Test
    fun `a change of the guest's devices sends the grant again with a new box`() = runBlocking {
        server.guestDevices = listOf(guestPhone)
        val grant = grantToBob()
        assertNotNull(awaitEnvelope(DeviceExchangeEnvelope.TYPE_GRANT) { !E2eSealedBox.addressesNobody(it.obj("sealed")) })

        server.pushGuestDevices(grant.grantId, listOf(guestTablet))
        val again = requireNotNull(
            awaitEnvelope(DeviceExchangeEnvelope.TYPE_GRANT) { open(it.obj("sealed"), grant.grantId, guestTablet) != null },
        )
        assertEquals(grant.grantId, again.string(DeviceExchangeEnvelope.KEY_GRANT_ID))
        assertEquals(null, open(again.obj("sealed"), grant.grantId, guestPhone))
    }

    @Test
    fun `a refused grant marks the oldest unanswered one`() = runBlocking {
        server.refuseGrants = true
        val grant = grantToBob()
        assertNotNull(awaitEnvelope(DeviceExchangeEnvelope.TYPE_GRANT))
        assertTrue(awaitState(grant.grantId, ExchangeBroadcastGrant.State.REFUSED))
        assertTrue(publisher.state.value is BroadcastExchangePublisher.PublishState.Published)
    }

    @Test
    fun `ungrant withdraws the grant and the next update drops its verifier`() = runBlocking {
        server.guestDevices = listOf(guestPhone)
        val grant = grantToBob()
        val guestUser = credentials.guestPair(grant.grantId)!!.user
        assertNotNull(awaitEnvelope(DeviceExchangeEnvelope.TYPE_BROADCAST_UPDATE) { verifierUsers(it).contains(guestUser) })

        assertTrue(publisher.ungrant(grant.grantId))
        grants.remove(grant.grantId)
        val ungrant = requireNotNull(awaitEnvelope(DeviceExchangeEnvelope.TYPE_UNGRANT)) { "ungrant sent" }
        assertEquals(grant.grantId, ungrant.string(DeviceExchangeEnvelope.KEY_GRANT_ID))
        assertNotNull(awaitEnvelope(DeviceExchangeEnvelope.TYPE_BROADCAST_UPDATE) { !verifierUsers(it).contains(guestUser) })
    }

    @Test
    fun `the end of the broadcast drops every grant`() = runBlocking {
        grantToBob()
        publisher.endAndAwait()
        assertTrue(grants.grants.value.isEmpty())
        assertFalse(server.received.any { it.type == DeviceExchangeEnvelope.TYPE_UNGRANT })
    }

    private fun verifierUsers(update: DeviceExchangeEnvelope): List<String> =
        (update.members.get("verifiers") as? JsonArray)?.map { it.asJsonObject.get("user").asString }.orEmpty()

    private inner class FakeGrantServer {
        val port: Int get() = socket.localPort
        val received = LinkedBlockingQueue<DeviceExchangeEnvelope>(512)

        @Volatile var guestDevices: List<E2eSelf> = emptyList()
        @Volatile var refuseGrants = false

        private val socket = ServerSocket(0)
        private val broadcastIds = LinkedBlockingQueue<String>(16)
        private val listed = mutableMapOf<String, List<E2eSelf>>()
        private var revision = 1

        @Volatile private var control: OutputStream? = null
        @Volatile private var running = true

        fun broadcastId(): String = broadcastIds.last()

        fun start() {
            thread(name = "fake-grant-server", isDaemon = true) {
                while (running) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: return@thread
                    thread(isDaemon = true) { serve(client) }
                }
            }
        }

        fun close() {
            running = false
            runCatching { socket.close() }
        }

        /** The server learns the guest's devices of [grantId] anew and tells the member in a `changed`. */
        @Synchronized
        fun pushGuestDevices(grantId: String, devices: List<E2eSelf>) {
            listed[grantId] = devices
            revision++
            write(
                DeviceExchangeEnvelope.of(DeviceExchangeEnvelope.TYPE_CHANGED) {
                    addProperty("revision", revision)
                    add("upserts", JsonObject().apply { add("grants", grantsJson(mapOf(grantId to devices))) })
                    add("removals", JsonObject())
                },
            )
        }

        private fun grantsJson(grants: Map<String, List<E2eSelf>>) = JsonArray().apply {
            grants.forEach { (grantId, devices) ->
                add(
                    JsonObject().apply {
                        addProperty("grantId", grantId)
                        add(
                            "devices",
                            JsonArray().apply {
                                devices.forEach { device ->
                                    add(
                                        JsonObject().apply {
                                            addProperty("deviceId", device.deviceId)
                                            add(E2eDeviceKey.KEY_E2E_KEY, device.key.toWire())
                                        },
                                    )
                                }
                            },
                        )
                    },
                )
            }
        }

        @Synchronized
        private fun write(envelope: DeviceExchangeEnvelope) {
            control?.let { runCatching { DeviceExchangeFrameCodec.write(it, envelope) } }
        }

        private fun serve(client: Socket) {
            val input = DataInputStream(client.getInputStream())
            val output = client.getOutputStream()
            try {
                received.put(DeviceExchangeFrameCodec.read(input) ?: return)
                control = output
                write(
                    DeviceExchangeEnvelope.of(DeviceExchangeEnvelope.TYPE_WELCOME) {
                        addProperty("account", "member")
                        addProperty("publicEndpoint", "exchange.example.net:44022")
                        addProperty("keepaliveSeconds", 30)
                        add("features", JsonArray().apply { listOf("directory", "tunnel", "sealed").forEach { add(it) } })
                    },
                )
                while (running) {
                    val envelope = DeviceExchangeFrameCodec.read(input) ?: break
                    received.put(envelope)
                    when (envelope.type) {
                        DeviceExchangeEnvelope.TYPE_LIST -> synchronized(this) {
                            write(
                                DeviceExchangeEnvelope.of(DeviceExchangeEnvelope.TYPE_DIRECTORY) {
                                    addProperty("revision", revision)
                                    add("devices", JsonArray())
                                    add("grants", grantsJson(listed))
                                },
                            )
                        }
                        DeviceExchangeEnvelope.TYPE_BROADCAST_START -> {
                            val id = envelope.obj("broadcast")?.get("broadcastId")?.asString.orEmpty()
                            broadcastIds.put(id)
                            write(
                                DeviceExchangeEnvelope.of(DeviceExchangeEnvelope.TYPE_BROADCAST_STARTED) {
                                    addProperty("broadcastId", id)
                                },
                            )
                        }
                        DeviceExchangeEnvelope.TYPE_GRANT -> onGrant(envelope)
                        else -> Unit
                    }
                }
            } catch (_: Exception) {
            } finally {
                runCatching { client.close() }
            }
        }

        private fun onGrant(envelope: DeviceExchangeEnvelope) {
            val grantId = envelope.string(DeviceExchangeEnvelope.KEY_GRANT_ID) ?: return
            if (refuseGrants) {
                write(DeviceExchangeEnvelope.refused(DeviceExchangeEnvelope.REASON_NOT_PERMITTED))
                return
            }
            write(
                DeviceExchangeEnvelope.of(DeviceExchangeEnvelope.TYPE_GRANTED) {
                    addProperty(DeviceExchangeEnvelope.KEY_GRANT_ID, grantId)
                },
            )
            // A grant the server holds for the first time names the guest's devices to the member (item DJ).
            val known = synchronized(this) { listed.containsKey(grantId) }
            if (!known) pushGuestDevices(grantId, guestDevices)
        }
    }

    private companion object {
        const val OWN_DEVICE = "MEMBER_PHONE"
        const val TOKEN = "TEST_DEVICE_TOKEN_CANARY_32_BYTES"
    }
}
