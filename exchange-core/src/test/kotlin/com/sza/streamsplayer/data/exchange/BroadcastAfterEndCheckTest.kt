package com.sza.streamsplayer.data.exchange

import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorDto
import com.sza.streamsplayer.data.broadcast.BroadcastEndpointDto
import com.sza.streamsplayer.domain.player.AfterEndAnswer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * LIVE-BROADCAST item T and item U, DEVICE-EXCHANGE item DY: the one reconnect after a stop tells an end (a refused
 * port, `404`, `410`, a tunnel refused `ended`) from silence, and one endpoint that answers keeps the broadcast alive.
 */
class BroadcastAfterEndCheckTest {

    private val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
    private val relayStatuses = ArrayDeque<Int?>()
    private val relayAsked = mutableListOf<String>()

    private val relayProbe = object : RelayStatusProbe {
        override fun status(endpoint: BroadcastEndpointDto): Int? {
            relayAsked += endpoint.url
            return relayStatuses.removeFirstOrNull()
        }
    }

    private val loopback = object : ExchangeConnector {
        override fun connect(host: String, port: Int, trust: ExchangeTrust): ExchangeConnection =
            ExchangeConnection(Socket(InetAddress.getLoopbackAddress(), server.localPort), "SHA256:test")
    }

    private val check = BroadcastAfterEndCheck(loopback, relayProbe) { _, _ -> true }

    @After
    fun closeServer() = server.close()

    @Test
    fun `a refused LAN port reads as an end`() {
        val closed = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }

        assertEquals(AfterEndAnswer.ENDED, check.check(descriptor(lan(closed))))
    }

    @Test
    fun `a LAN 404 is an end and any other answer is the stream alive`() {
        answerHttp("HTTP/1.1 404 Not Found\r\n\r\n")
        assertEquals(AfterEndAnswer.ENDED, check.check(descriptor(lan(server.localPort))))

        answerHttp("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n")
        assertEquals(AfterEndAnswer.ALIVE, check.check(descriptor(lan(server.localPort))))
    }

    @Test
    fun `the relay's 404 and 410 are an end, its silence is no answer`() {
        listOf(404 to AfterEndAnswer.ENDED, 410 to AfterEndAnswer.ENDED, 200 to AfterEndAnswer.ALIVE,
            null to AfterEndAnswer.NO_ANSWER).forEach { (status, expected) ->
            relayStatuses += status
            assertEquals("status $status", expected, check.check(descriptor(RELAY)))
        }
    }

    @Test
    fun `a tunnel refused ended is an end, unavailable is no answer, connected is alive`() {
        answerTunnel(DeviceExchangeEnvelope.of(DeviceExchangeEnvelope.TYPE_REFUSED) {
            addProperty(DeviceExchangeEnvelope.KEY_REASON, DeviceExchangeEnvelope.REASON_ENDED)
        })
        assertEquals(AfterEndAnswer.ENDED, check.check(descriptor(TUNNEL)))

        answerTunnel(DeviceExchangeEnvelope.of(DeviceExchangeEnvelope.TYPE_REFUSED) {
            addProperty(DeviceExchangeEnvelope.KEY_REASON, DeviceExchangeEnvelope.REASON_UNAVAILABLE)
        })
        assertEquals(AfterEndAnswer.NO_ANSWER, check.check(descriptor(TUNNEL)))

        answerTunnel(DeviceExchangeEnvelope.of(DeviceExchangeEnvelope.TYPE_CONNECTED))
        assertEquals(AfterEndAnswer.ALIVE, check.check(descriptor(TUNNEL)))
    }

    @Test
    fun `a refusal anywhere outranks silence, and one answer that plays wins at once`() {
        val closed = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }

        relayStatuses += null
        assertEquals(AfterEndAnswer.ENDED, check.check(descriptor(RELAY, lan(closed))))

        relayStatuses += 200
        relayAsked.clear()
        assertEquals(AfterEndAnswer.ALIVE, check.check(descriptor(RELAY, RELAY)))
        assertEquals(1, relayAsked.size)
    }

    @Test
    fun `an endpoint this device does not play is not asked`() {
        val relayOnly = BroadcastAfterEndCheck(loopback, relayProbe) { _, transport -> transport != "RELAY" }
        relayStatuses += 410

        assertEquals(AfterEndAnswer.NO_ANSWER, relayOnly.check(descriptor(RELAY)))
        assertTrue(relayAsked.isEmpty())
    }

    private fun answerHttp(response: String) = thread(isDaemon = true) {
        server.accept().use { socket ->
            socket.getInputStream().bufferedReader().readLine()
            socket.getOutputStream().apply { write(response.toByteArray()); flush() }
        }
    }

    private fun answerTunnel(answer: DeviceExchangeEnvelope) = thread(isDaemon = true) {
        server.accept().use { socket ->
            DeviceExchangeFrameCodec.read(socket.getInputStream())
            DeviceExchangeFrameCodec.write(socket.getOutputStream(), answer)
            socket.getOutputStream().flush()
        }
    }

    private fun lan(port: Int) = BroadcastEndpointDto(url = "http://127.0.0.1:$port/live", transport = "HTTP")

    private fun descriptor(vararg endpoints: BroadcastEndpointDto) =
        BroadcastDescriptorDto(url = endpoints.first().url, mode = "AUDIO_ONLY", endpoints = endpoints.toList())

    private companion object {
        val RELAY = BroadcastEndpointDto(url = "https://exchange.example.org:8443/v2/b/AbCdEfGh12/stream",
            transport = "RELAY", certFingerprint = "SHA256:pin")
        val TUNNEL = BroadcastEndpointDto(url = "fmsx://exchange.example.org:8443/b/AbCdEfGh12/http",
            transport = "TUNNEL", certFingerprint = "SHA256:pin")
    }
}
