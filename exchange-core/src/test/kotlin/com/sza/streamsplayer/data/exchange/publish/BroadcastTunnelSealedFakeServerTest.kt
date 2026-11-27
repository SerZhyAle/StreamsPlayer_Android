package com.sza.streamsplayer.data.exchange.publish

import com.google.gson.JsonArray
import com.sza.streamsplayer.data.exchange.BroadcastTunnelIdentity
import com.sza.streamsplayer.data.exchange.BroadcastTunnelTls
import com.sza.streamsplayer.data.exchange.DeviceExchangeAccountEntry
import com.sza.streamsplayer.data.exchange.DeviceExchangeEnvelope
import com.sza.streamsplayer.data.exchange.DeviceExchangeFrameCodec
import com.sza.streamsplayer.data.exchange.ExchangeConnection
import com.sza.streamsplayer.data.exchange.ExchangeConnector
import com.sza.streamsplayer.data.exchange.ExchangeTrust
import com.sza.streamsplayer.data.exchange.InMemorySecretStore
import com.sza.streamsplayer.data.exchange.TunnelTestIdentity
import com.sza.streamsplayer.data.exchange.session.DeviceExchangeAccountClient
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import kotlin.concurrent.thread

/**
 * S0032 scope 7, the tunnel half of the fake-server run: a sealed broadcast's tunnel bridges through the producer's
 * real TLS identity (contract DEVICE-EXCHANGE 27 item DM), and the exchange server, which carries every byte of the
 * data stream after `attach`, records them and finds neither the listener's request nor the broadcast's media.
 */
class BroadcastTunnelSealedFakeServerTest {

    /** The exchange server's side of the tunnel data stream; it accepts the producer's `hello` and `attach`. */
    private val exchange = ServerSocket(0, BACKLOG, InetAddress.getLoopbackAddress()).apply { soTimeout = TIMEOUT_MS }

    /** The producer's local broadcast HTTP service the tunnel bridges to. */
    private val service = ServerSocket(0, BACKLOG, InetAddress.getLoopbackAddress())
    private val serviceSaw = Recorder()
    private val closeables = mutableListOf<AutoCloseable>(exchange, service)

    private val entry = DeviceExchangeAccountEntry("127.0.0.1", exchange.localPort, "owner", "phone-a")

    init {
        thread(name = "fake-broadcast-service", isDaemon = true) {
            while (true) {
                val client = try {
                    service.accept()
                } catch (_: IOException) {
                    return@thread
                }
                thread(isDaemon = true) {
                    client.use { serveOnce(it) }
                }
            }
        }
    }

    @After
    fun tearDown() {
        closeables.asReversed().forEach { runCatching { it.close() } }
    }

    private fun acceptor(identity: BroadcastTunnelIdentity?): BroadcastTunnelAcceptor {
        val secrets = InMemorySecretStore()
        runBlocking { secrets.save(entry, TOKEN) }
        val connector = object : ExchangeConnector {
            override fun connect(host: String, port: Int, trust: ExchangeTrust): ExchangeConnection =
                ExchangeConnection(Socket(host, port), "SHA256:fake-exchange")
        }
        return BroadcastTunnelAcceptor(
            accountClient = DeviceExchangeAccountClient(connector, secrets),
            entry = entry,
            ownBroadcastId = BROADCAST,
            localPort = { scheme -> if (scheme == "http") service.localPort else null },
            tunnelIdentity = identity,
            sealed = true,
        ).also { made -> closeables.add(AutoCloseable { made.close() }) }
    }

    private fun open() = DeviceExchangeEnvelope.of(DeviceExchangeEnvelope.TYPE_OPEN) {
        addProperty("tunnelId", TUNNEL)
        addProperty("broadcastId", BROADCAST)
        addProperty("scheme", "http")
    }

    /** Answers the producer's `hello` and reads its `attach`; from then on the stream is the bridge's bytes. */
    private fun acceptAttached(): Socket {
        val stream = exchange.accept().also(closeables::add)
        stream.soTimeout = TIMEOUT_MS
        val hello = DeviceExchangeFrameCodec.read(stream.getInputStream())
        assertEquals(DeviceExchangeEnvelope.TYPE_HELLO, hello?.type)
        DeviceExchangeFrameCodec.write(
            stream.getOutputStream(),
            DeviceExchangeEnvelope.of(DeviceExchangeEnvelope.TYPE_WELCOME) {
                addProperty("account", "owner")
                add("features", JsonArray().apply { listOf("directory", "tunnel", "relay", "sealed").forEach(::add) })
            },
        )
        val attach = DeviceExchangeFrameCodec.read(stream.getInputStream())
        assertEquals(DeviceExchangeEnvelope.TYPE_ATTACH, attach?.type)
        assertEquals(TUNNEL, attach?.string("tunnelId"))
        return stream
    }

    @Test
    fun `the server carrying a sealed tunnel records every byte and finds no clear request or media`() {
        acceptor(BroadcastTunnelIdentity(TunnelTestIdentity.context(), TunnelTestIdentity.pin)).onOpen(open())
        val stream = acceptAttached()
        val fromProducer = Recorder()
        val toProducer = Recorder()

        // The listener's side, through the server: TLS pinned to the leaf the record's box names.
        val tls = BroadcastTunnelTls.connect(
            TunnelTestIdentity.pin,
            Tap(stream.getInputStream(), fromProducer),
            TapOut(stream.getOutputStream(), toProducer),
            stream,
        ).also(closeables::add)
        tls.soTimeout = TIMEOUT_MS
        tls.outputStream.apply {
            write(REQUEST)
            flush()
        }
        val answer = readExactly(tls.inputStream, RESPONSE.size)

        assertArrayEquals("the listener hears the clear broadcast", RESPONSE, answer)
        assertTrue("the local service got the clear request", indexOf(serviceSaw.bytes(), REQUEST_MARKER) >= 0)
        val carriedDown = fromProducer.bytes()
        val carriedUp = toProducer.bytes()
        assertTrue("the server carried the answer", carriedDown.size > RESPONSE.size)
        assertEquals("no clear media in what the server carried", -1, indexOf(carriedDown, MEDIA_MARKER))
        assertEquals("no clear status line in what the server carried", -1, indexOf(carriedDown, STATUS_LINE))
        assertEquals("no clear request in what the server carried", -1, indexOf(carriedUp, REQUEST_MARKER))
    }

    @Test
    fun `a listener pinned to another leaf fails the handshake and the service hears nothing`() {
        acceptor(BroadcastTunnelIdentity(TunnelTestIdentity.context(), TunnelTestIdentity.pin)).onOpen(open())
        val stream = acceptAttached()

        assertThrows(IOException::class.java) {
            BroadcastTunnelTls.connect(OTHER_PIN, stream.getInputStream(), stream.getOutputStream(), stream)
                .also(closeables::add)
        }
        assertEquals("nothing reached the local service", 0, serviceSaw.bytes().size)
    }

    @Test
    fun `a sealed broadcast without a tunnel identity opens no stream to the server`() {
        exchange.soTimeout = REFUSAL_WAIT_MS
        acceptor(identity = null).onOpen(open())

        assertThrows(SocketTimeoutException::class.java) { exchange.accept().also(closeables::add) }
        assertEquals(0, serviceSaw.bytes().size)
    }

    // ---------------------------------------------------------------- fixtures

    private fun serveOnce(client: Socket) {
        client.soTimeout = TIMEOUT_MS
        val head = ByteArrayOutputStream()
        val input = client.getInputStream()
        while (indexOf(head.toByteArray(), HEAD_END) < 0) {
            val byte = input.read()
            if (byte < 0) return
            head.write(byte)
            serviceSaw.write(byteArrayOf(byte.toByte()), 0, 1)
        }
        client.getOutputStream().apply {
            write(RESPONSE)
            flush()
        }
    }

    private fun readExactly(input: InputStream, size: Int): ByteArray {
        val out = ByteArray(size)
        var at = 0
        while (at < size) {
            val read = input.read(out, at, size - at)
            if (read < 0) break
            at += read
        }
        return out.copyOf(at)
    }

    private class Recorder {
        private val buffer = ByteArrayOutputStream()

        @Synchronized
        fun write(bytes: ByteArray, offset: Int, length: Int) = buffer.write(bytes, offset, length)

        @Synchronized
        fun bytes(): ByteArray = buffer.toByteArray()
    }

    private class Tap(input: InputStream, private val recorder: Recorder) : FilterInputStream(input) {
        override fun read(): Int = super.read().also { if (it >= 0) recorder.write(byteArrayOf(it.toByte()), 0, 1) }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            super.read(buffer, offset, length).also { if (it > 0) recorder.write(buffer, offset, it) }
    }

    private class TapOut(output: OutputStream, private val recorder: Recorder) : FilterOutputStream(output) {
        override fun write(byte: Int) {
            recorder.write(byteArrayOf(byte.toByte()), 0, 1)
            out.write(byte)
        }

        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            recorder.write(buffer, offset, length)
            out.write(buffer, offset, length)
        }
    }

    private companion object {
        const val TOKEN = "TUNNEL_TEST_DEVICE_TOKEN"
        const val BROADCAST = "b-0123456789abcdef0123456789abcdef"
        const val TUNNEL = "t-fedcba9876543210"
        const val OTHER_PIN = "SHA256:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
        const val TIMEOUT_MS = 10_000
        const val REFUSAL_WAIT_MS = 1_500
        const val BACKLOG = 4
        val REQUEST_MARKER = "X-Listener-Canary: S0032-REQUEST".toByteArray(Charsets.US_ASCII)
        val REQUEST = "GET /live-audio.aac HTTP/1.1\r\nHost: 127.0.0.1\r\n".toByteArray(Charsets.US_ASCII) +
            REQUEST_MARKER + "\r\n\r\n".toByteArray(Charsets.US_ASCII)
        val STATUS_LINE = "HTTP/1.0 200 OK".toByteArray(Charsets.US_ASCII)
        val MEDIA_MARKER = "S0032-CLEAR-BROADCAST-MEDIA-0123456789".toByteArray(Charsets.US_ASCII)
        val RESPONSE = STATUS_LINE + "\r\nContent-Type: audio/aac\r\n\r\n".toByteArray(Charsets.US_ASCII) + MEDIA_MARKER
        val HEAD_END = "\r\n\r\n".toByteArray(Charsets.US_ASCII)

        fun indexOf(bytes: ByteArray, wanted: ByteArray): Int =
            (0..bytes.size - wanted.size).firstOrNull { at -> wanted.indices.all { bytes[at + it] == wanted[it] } } ?: -1
    }
}
