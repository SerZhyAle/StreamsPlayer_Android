package com.sza.streamsplayer.data.exchange.session

import com.sza.streamsplayer.data.exchange.DeviceExchangeAccountEntry
import com.sza.streamsplayer.data.exchange.DeviceExchangeEnvelope
import com.sza.streamsplayer.data.exchange.DeviceExchangeFrameCodec
import com.sza.streamsplayer.data.exchange.ExchangeConnection
import com.sza.streamsplayer.data.exchange.ExchangeConnector
import com.sza.streamsplayer.data.exchange.ExchangeTrust
import com.sza.streamsplayer.data.exchange.InMemoryDeviceExchangeE2eKeyStore
import com.sza.streamsplayer.data.exchange.InMemorySecretStore
import com.sza.streamsplayer.data.security.e2e.E2eDeviceKey
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** The `command-v1` declaration of REMOTE-CONTROL rule 1 at `enroll`, sent only beside `e2e-v1` (DEVICE-EXCHANGE item GC). */
class EnrollCommandCapabilityTest {

    private val server = ServerSocket(0)

    private val connector = object : ExchangeConnector {
        override fun connect(host: String, port: Int, trust: ExchangeTrust): ExchangeConnection =
            ExchangeConnection(Socket(host, port), "SHA256:fakecert")
    }

    private val entry = DeviceExchangeAccountEntry("127.0.0.1", server.localPort, "owner", "TARGET_DEVICE_0001")

    private val enrollment = DeviceExchangeEnrollment(
        deviceName = "Android",
        productVersion = "26.1124.1200",
        capabilities = listOf(DeviceExchangeEnrollment.CAPABILITY_COMMAND_V1),
    )

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun `a device with a key declares command-v1 beside e2e-v1`() = runBlocking {
        val client = DeviceExchangeAccountClient(connector, InMemorySecretStore(), e2eKeys = InMemoryDeviceExchangeE2eKeyStore())
        val frame = enrollFrame(client)
        assertEquals(listOf(DeviceExchangeEnrollment.CAPABILITY_COMMAND_V1, E2eDeviceKey.CAPABILITY), capabilities(frame))
        assertNotNull(frame.obj(E2eDeviceKey.KEY_E2E_KEY))
    }

    @Test
    fun `a keyless device drops command-v1 and declares no capability`() = runBlocking {
        val client = DeviceExchangeAccountClient(connector, InMemorySecretStore())
        val frame = enrollFrame(client)
        assertNull(frame.members.get("capabilities"))
        assertNull(frame.obj(E2eDeviceKey.KEY_E2E_KEY))
    }

    private suspend fun enrollFrame(client: DeviceExchangeAccountClient): DeviceExchangeEnvelope {
        val asked = ArrayBlockingQueue<DeviceExchangeEnvelope>(1)
        thread(isDaemon = true) {
            server.accept().use { socket ->
                socket.soTimeout = 5_000
                asked.put(checkNotNull(DeviceExchangeFrameCodec.read(socket.getInputStream())))
                DeviceExchangeFrameCodec.write(socket.getOutputStream(), DeviceExchangeEnvelope.of(DeviceExchangeEnvelope.TYPE_REFUSED) {
                    addProperty(DeviceExchangeEnvelope.KEY_REASON, "bad-credentials")
                })
            }
        }
        client.enroll(entry, DeviceExchangeCredential.Password("Pass1234".toCharArray()), enrollment)
        val frame = checkNotNull(asked.poll(5, TimeUnit.SECONDS))
        assertEquals(DeviceExchangeEnvelope.TYPE_ENROLL, frame.type)
        return frame
    }

    private fun capabilities(frame: DeviceExchangeEnvelope): List<String> =
        checkNotNull(frame.members.getAsJsonArray("capabilities")).map { it.asString }
}
