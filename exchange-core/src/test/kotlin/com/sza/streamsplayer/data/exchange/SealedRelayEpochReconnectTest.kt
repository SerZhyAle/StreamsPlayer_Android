package com.sza.streamsplayer.data.exchange

import com.sza.streamsplayer.data.security.e2e.E2eRelayRecords
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * S0032 scope 7, the unknown-epoch probe (contract DEVICE-EXCHANGE 27 item DL): a listener that meets a media record
 * of an epoch it holds no key for reconnects once for the current header chunk and plays on from its ring; a second
 * unknown epoch on the replacement stream ends the stream (`sealed-failed`) with no third connection.
 */
class SealedRelayEpochReconnectTest {

    private val upstream = ServerSocket(0, BACKLOG, InetAddress.getLoopbackAddress())
    private val closeables = mutableListOf<AutoCloseable>(upstream)
    private val opened = AtomicInteger()

    private val groupKey = ByteArray(E2eRelayRecords.GROUP_KEY_LENGTH) { (it + 1).toByte() }
    private val epochKeys = mapOf(
        1L to ByteArray(E2eRelayRecords.EPOCH_KEY_LENGTH) { 0x11 },
        2L to ByteArray(E2eRelayRecords.EPOCH_KEY_LENGTH) { 0x22 },
        3L to ByteArray(E2eRelayRecords.EPOCH_KEY_LENGTH) { 0x33 },
    )

    @After
    fun tearDown() {
        closeables.asReversed().forEach { runCatching { it.close() } }
    }

    private fun ring(epoch: Long) =
        E2eRelayRecords.encodeKeyRing(BROADCAST, epoch, MEDIA_TYPE, epochKeys.getValue(epoch), listOf(groupKey))

    private fun media(epoch: Long, text: String) = E2eRelayRecords.encodeMedia(
        BROADCAST, epoch, epochKeys.getValue(epoch), FLAG_JOINABLE, text.toByteArray(Charsets.US_ASCII),
    )

    @Test
    fun `an unknown epoch reconnects once and plays on from the new ring`() {
        // The relay replaced the epoch between the two listen streams: the first one ends in an epoch-2 record.
        serve(
            listOf(ring(1), media(1, "AAA"), media(2, "LOST")),
            listOf(ring(2), media(2, "BBB"), media(2, "CCC")),
        )

        val (head, body) = play()

        assertTrue(head, head.startsWith("HTTP/1.1 200"))
        assertTrue(head, head.contains("Content-Type: $MEDIA_TYPE"))
        assertEquals("one reconnect for the current header chunk", 2, opened.get())
        assertEquals("AAABBBCCC", body)
    }

    @Test
    fun `a second unknown epoch ends the stream without a third connection`() {
        serve(
            listOf(ring(1), media(1, "AAA"), media(2, "LOST")),
            listOf(ring(1), media(3, "LOST")),
            listOf(ring(3), media(3, "NEVER")),
        )

        val (_, body) = play()

        assertEquals("the replacement stream is the only reconnect", 2, opened.get())
        assertEquals("AAA", body)
    }

    // ---------------------------------------------------------------- fixtures

    /** One listen answer per connection, in order; each payload is one HTTP chunk of the relay body. */
    private fun serve(vararg answers: List<ByteArray>) {
        thread(name = "fake-relay", isDaemon = true) {
            for (payloads in answers) {
                val peer = try {
                    upstream.accept()
                } catch (_: IOException) {
                    return@thread
                }
                peer.use { answer(it, payloads) }
            }
        }
    }

    private fun answer(peer: Socket, payloads: List<ByteArray>) {
        val input = peer.getInputStream()
        var line = readLine(input)
        while (line.isNotEmpty()) line = readLine(input)
        val out = ByteArrayOutputStream()
        out.write(
            "HTTP/1.1 200 OK\r\nContent-Type: ${E2eRelayRecords.CONTENT_TYPE}\r\nTransfer-Encoding: chunked\r\n\r\n"
                .toByteArray(Charsets.US_ASCII),
        )
        payloads.forEach { payload ->
            out.write("${Integer.toHexString(payload.size)}\r\n".toByteArray(Charsets.US_ASCII))
            out.write(payload)
            out.write(CRLF)
        }
        out.write("0\r\n\r\n".toByteArray(Charsets.US_ASCII))
        peer.getOutputStream().apply {
            write(out.toByteArray())
            flush()
        }
    }

    /** Plays the proxy as a player does and returns the answer's head and its clear body. */
    private fun play(): Pair<String, String> {
        val proxy = SealedRelayProxy(
            label = "epoch-test",
            path = "/v2/b/$BROADCAST/stream",
            host = "exchange.example",
            broadcastId = BROADCAST,
            groupKey = groupKey,
        ) {
            opened.incrementAndGet()
            ExchangeConnection(Socket(InetAddress.getLoopbackAddress(), upstream.localPort), "")
        }.also(closeables::add)

        val answer = Socket("127.0.0.1", proxy.port).use { client ->
            client.soTimeout = TIMEOUT_MS
            client.getOutputStream().apply {
                write("GET /v2/b/x/stream HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n".toByteArray(Charsets.US_ASCII))
                flush()
            }
            client.getInputStream().readBytes()
        }
        val split = indexOf(answer, HEAD_END)
        if (split < 0) return String(answer, Charsets.US_ASCII) to ""
        val head = String(answer, 0, split, Charsets.US_ASCII)
        val body = String(answer.copyOfRange(split + HEAD_END.size, answer.size), Charsets.US_ASCII)
        return head to body
    }

    private fun readLine(input: InputStream): String {
        val line = StringBuilder()
        var byte = input.read()
        while (byte >= 0 && byte != '\n'.code) {
            if (byte != '\r'.code) line.append(byte.toChar())
            byte = input.read()
        }
        return line.toString()
    }

    private fun indexOf(bytes: ByteArray, wanted: ByteArray): Int =
        (0..bytes.size - wanted.size).firstOrNull { at -> wanted.indices.all { bytes[at + it] == wanted[it] } } ?: -1

    private companion object {
        const val BROADCAST = "b-0123456789abcdef0123456789abcdef"
        const val MEDIA_TYPE = "audio/aac"
        const val FLAG_JOINABLE = 0x01
        const val TIMEOUT_MS = 10_000
        const val BACKLOG = 4
        val CRLF = "\r\n".toByteArray(Charsets.US_ASCII)
        val HEAD_END = "\r\n\r\n".toByteArray(Charsets.US_ASCII)
    }
}
