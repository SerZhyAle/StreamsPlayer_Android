package com.sza.streamsplayer.data.exchange

import com.sza.streamsplayer.data.broadcast.BroadcastEndpointDto
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** LIVE-BROADCAST item S: the relay status probe reads the status line alone and closes; silence is no answer. */
class RelayStatusProbeTest {

    private val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
    private val connected = mutableListOf<Pair<String, Int>>()
    private val pins = mutableListOf<String?>()

    private val loopback = object : ExchangeConnector {
        override fun connect(host: String, port: Int, trust: ExchangeTrust): ExchangeConnection {
            connected += host to port
            pins += (trust as ExchangeTrust.Verified).pinned
            return ExchangeConnection(Socket(InetAddress.getLoopbackAddress(), server.localPort), "SHA256:test")
        }
    }

    @After
    fun closeServer() = server.close()

    @Test
    fun `each relay answer of item S is read from its status line`() {
        listOf(404, 503, 200, 401).forEach { code ->
            answer("HTTP/1.1 $code Status\r\nContent-Length: 0\r\n\r\n")
            assertEquals(code, PinnedRelayStatusProbe(loopback).status(relay()))
        }
    }

    @Test
    fun `the probe sends one GET of the relay path and stops at the status line of a streaming answer`() {
        val request = answer("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n" + "f".repeat(STREAM_BYTES))

        assertEquals(200, PinnedRelayStatusProbe(loopback).status(relay()))

        val head = request.get(WAIT_S, TimeUnit.SECONDS)
        assertEquals("GET /v2/b/AbCdEfGh12/stream HTTP/1.1", head.lineSequence().first())
        assertTrue(head.contains("Host: exchange.example.org:8443\r\n"))
        assertEquals(listOf("exchange.example.org" to 8443), connected)
        assertEquals(listOf<String?>(PIN), pins)
    }

    @Test
    fun `the default port is 443 and is left out of the Host header`() {
        val request = answer("HTTP/1.1 404 Not Found\r\n\r\n")

        assertEquals(404, PinnedRelayStatusProbe(loopback).status(relay("https://exchange.example.org/v2/b/x/stream")))

        assertTrue(request.get(WAIT_S, TimeUnit.SECONDS).contains("Host: exchange.example.org\r\n"))
        assertEquals(listOf("exchange.example.org" to 443), connected)
    }

    @Test
    fun `a relay that closes without a status line, or an unreachable one, is no answer`() {
        answer("")
        assertNull(PinnedRelayStatusProbe(loopback).status(relay()))

        val refused = object : ExchangeConnector {
            override fun connect(host: String, port: Int, trust: ExchangeTrust): ExchangeConnection =
                throw ExchangeCertificateChangedException("SHA256:old", "SHA256:new")
        }
        assertNull(PinnedRelayStatusProbe(refused).status(relay()))
        val silent = object : ExchangeConnector {
            override fun connect(host: String, port: Int, trust: ExchangeTrust): ExchangeConnection =
                throw IOException("unreachable")
        }
        assertNull(PinnedRelayStatusProbe(silent).status(relay()))
    }

    @Test
    fun `an unreadable relay address is no answer and opens nothing`() {
        assertNull(PinnedRelayStatusProbe(loopback).status(relay("not a url")))
        assertNull(PinnedRelayStatusProbe(loopback).status(relay("https:///v2/b/x/stream")))
        assertEquals(emptyList<Pair<String, Int>>(), connected)
    }

    /** Accepts one connection, reads the request head, writes [response] and closes; completes with the head. */
    private fun answer(response: String): CompletableFuture<String> {
        val head = CompletableFuture<String>()
        thread(isDaemon = true) {
            runCatching {
                server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
                    val text = StringBuilder()
                    var line = reader.readLine()
                    while (!line.isNullOrEmpty()) {
                        text.append(line).append("\r\n")
                        line = reader.readLine()
                    }
                    head.complete(text.toString())
                    socket.getOutputStream().apply {
                        write(response.toByteArray(Charsets.US_ASCII))
                        flush()
                    }
                }
            }.onFailure { head.completeExceptionally(it) }
        }
        return head
    }

    private fun relay(url: String = RELAY_URL) =
        BroadcastEndpointDto(url = url, transport = "RELAY", certFingerprint = PIN)

    private companion object {
        const val RELAY_URL = "https://exchange.example.org:8443/v2/b/AbCdEfGh12/stream"
        const val PIN = "SHA256:47DEQpj8HBSa+/TImW+5JCeuQeRkm5NMpJWZG3hSuFU"
        const val STREAM_BYTES = 64 * 1024
        const val WAIT_S = 5L
    }
}
