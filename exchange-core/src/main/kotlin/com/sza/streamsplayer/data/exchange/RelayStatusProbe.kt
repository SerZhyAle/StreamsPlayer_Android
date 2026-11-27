package com.sza.streamsplayer.data.exchange

import com.sza.streamsplayer.data.broadcast.BroadcastEndpointDto
import java.io.IOException
import java.io.InputStream
import java.net.URI
import javax.inject.Inject
import javax.inject.Singleton
import com.sza.streamsplayer.data.exchange.ExchangeLog as Timber

/** S4692: the HTTP status the relay answers for a broadcast, or null when the server did not answer. */
interface RelayStatusProbe {

    fun status(endpoint: BroadcastEndpointDto): Int?
}

/**
 * LIVE-BROADCAST item S: a `GET` of the relay URL over the pinned exchange connector that reads the status line and
 * closes at once, so waiting for a pending broadcast spends no listener slot of the producer (consumer rule 5).
 *
 * Carried from FastMediaSorter's watch `WearRelayStatusProbe` into the shared library, so the phone and the watch
 * ask the relay the same way; [endpoint] is the descriptor's `RELAY` endpoint, its pin the one the descriptor states.
 */
@Singleton
class PinnedRelayStatusProbe @Inject constructor(
    private val connector: ExchangeConnector,
) : RelayStatusProbe {

    override fun status(endpoint: BroadcastEndpointDto): Int? {
        val uri = runCatching { URI(endpoint.url) }.getOrNull() ?: return null
        val host = uri.host?.takeIf(String::isNotBlank) ?: return null
        val port = uri.port.takeIf { it != -1 } ?: HTTPS_PORT
        val path = uri.rawPath?.takeIf(String::isNotEmpty) ?: "/"
        val pin = endpoint.certFingerprint?.takeIf(String::isNotBlank)
        return try {
            connector.connect(host.removeSurrounding("[", "]"), port, pin)
                .use { connection ->
                    connection.socket.soTimeout = READ_TIMEOUT_MS
                    connection.output.apply {
                        write(request(path, host, port).toByteArray(Charsets.US_ASCII))
                        flush()
                    }
                    statusLine(connection.input).split(' ', limit = STATUS_PARTS).getOrNull(1)?.toIntOrNull()
                }
        } catch (e: IOException) {
            // DEVICE-EXCHANGE 7.9: neither the server address nor the broadcast id reaches a log.
            Timber.v("PinnedRelayStatusProbe: the relay did not answer - %s", e.javaClass.simpleName)
            null
        }
    }

    private fun request(path: String, host: String, port: Int): String {
        val authority = if (port == HTTPS_PORT) host else "$host:$port"
        return "GET $path HTTP/1.1\r\nHost: $authority\r\nConnection: close\r\n\r\n"
    }

    // Bounded byte by byte: a relay that starts streaming at once must not hold the probe past the status line.
    private fun statusLine(input: InputStream): String {
        val line = StringBuilder()
        while (line.length < MAX_STATUS_LINE) {
            val next = input.read()
            if (next < 0 || next == LINE_FEED) break
            line.append(next.toChar())
        }
        return line.toString().trimEnd('\r')
    }

    private companion object {
        const val READ_TIMEOUT_MS = 5_000
        const val HTTPS_PORT = 443
        const val MAX_STATUS_LINE = 64
        const val LINE_FEED = '\n'.code
        const val STATUS_PARTS = 3
    }
}
