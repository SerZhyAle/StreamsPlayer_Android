package com.sza.streamsplayer.data.exchange

import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorDto
import com.sza.streamsplayer.data.broadcast.BroadcastEndpointDto
import com.sza.streamsplayer.domain.player.AfterEndAnswer
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.util.Locale
import com.sza.streamsplayer.data.exchange.ExchangeLog as Timber

/**
 * LIVE-BROADCAST item T with item U and DEVICE-EXCHANGE item DY: the one reconnect asked after a played broadcast
 * stopped, of every endpoint this device plays, in the descriptor's order. One endpoint that still answers wins - a
 * sign-out ends only the routes through the server and the LAN keeps playing - and a refusal anywhere outranks
 * silence everywhere else.
 *
 * Carried from FastMediaSorter's CheckBroadcastAfterEndUseCase (S4444) and the after-end half of its
 * BroadcastEndpointProbe, which this tree replaces by [BroadcastEndpointResolver] (S0021): the same endpoints the walk
 * plays, the relay asked through [RelayStatusProbe], the tunnel through [ExchangeTunnelProxy]. Blocking; the caller
 * runs it on an IO dispatcher.
 */
class BroadcastAfterEndCheck(
    private val connector: ExchangeConnector,
    private val relayStatus: RelayStatusProbe = PinnedRelayStatusProbe(connector),
    private val supports: (String, String) -> Boolean = ExchangeReceiverDeclaration::canPlay,
) {

    fun check(descriptor: BroadcastDescriptorDto): AfterEndAnswer {
        val answers = mutableListOf<AfterEndAnswer>()
        for (endpoint in descriptor.getEffectiveEndpoints().filter { supports(it.mode, it.transport) }) {
            val answer = ask(endpoint)
            answers += answer
            if (answer == AfterEndAnswer.ALIVE) break
        }
        return when {
            AfterEndAnswer.ALIVE in answers -> AfterEndAnswer.ALIVE
            AfterEndAnswer.ENDED in answers -> AfterEndAnswer.ENDED
            else -> AfterEndAnswer.NO_ANSWER
        }
    }

    private fun ask(endpoint: BroadcastEndpointDto): AfterEndAnswer = when (endpoint.transport.uppercase(Locale.ROOT)) {
        "HTTP", "RTSP" -> lan(endpoint.url)
        "RELAY" -> relayStatus.status(endpoint).let { answerOf(it, it != null) }
        "TUNNEL" -> tunnel(endpoint)
        else -> AfterEndAnswer.NO_ANSWER
    }

    /** A refused port is an end at once; otherwise the first request's status line decides. */
    private fun lan(url: String): AfterEndAnswer {
        val uri = runCatching { URI(url) }.getOrNull()
        val host = uri?.host ?: return AfterEndAnswer.NO_ANSWER
        val port = uri.port.takeIf { it > 0 } ?: defaultPort(uri.scheme)
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host.removeSurrounding("[", "]"), port), LAN_TIMEOUT_MS)
                socket.soTimeout = LAN_TIMEOUT_MS
                socket.getOutputStream().apply {
                    write(firstRequest(uri, url).toByteArray(Charsets.US_ASCII))
                    flush()
                }
                val line = socket.getInputStream().bufferedReader(Charsets.US_ASCII).readLine()
                answerOf(line?.split(' ', limit = STATUS_PARTS)?.getOrNull(1)?.toIntOrNull(), line != null)
            }
        } catch (e: ConnectException) {
            Timber.d("BroadcastAfterEndCheck: LAN endpoint refused after the end - ${e.javaClass.simpleName}")
            AfterEndAnswer.ENDED
        } catch (e: IOException) {
            Timber.d("BroadcastAfterEndCheck: LAN endpoint silent after the end - ${e.javaClass.simpleName}")
            AfterEndAnswer.NO_ANSWER
        }
    }

    /**
     * One `connect` for the broadcast, closed at once. Only a refusal `ended` is an end (item DY): `unavailable` also
     * stands for a broadcast at its tunnel limit and for what a 1.9 server answers for an ended one, so it stays the
     * bounded reconnect of section 5.2 item 3 (item U). Any other refusal and a broken connection are silence.
     */
    private fun tunnel(endpoint: BroadcastEndpointDto): AfterEndAnswer {
        val uri = runCatching { URI(endpoint.url) }.getOrNull()
        val host = uri?.host?.removeSurrounding("[", "]")?.takeIf(String::isNotBlank) ?: return AfterEndAnswer.NO_ANSWER
        val segments = uri.rawPath?.split('/').orEmpty()
        if (!uri.scheme.equals(TUNNEL_SCHEME, ignoreCase = true) || segments.size != TUNNEL_SEGMENTS ||
            segments[1] != "b" || segments[2].isBlank()) {
            return AfterEndAnswer.NO_ANSWER
        }
        val port = uri.port.takeIf { it != -1 } ?: HTTPS_DEFAULT_PORT
        val proxy = ExchangeTunnelProxy(connector, host, port, segments[2], segments[3],
            endpoint.certFingerprint?.takeIf(String::isNotBlank))
        return try {
            proxy.connect(TUNNEL_TIMEOUT_MS)
            AfterEndAnswer.ALIVE
        } catch (e: ExchangeTunnelUnavailableException) {
            Timber.d("BroadcastAfterEndCheck: tunnel refused after the end - ${e.reason}")
            if (e.reason == DeviceExchangeEnvelope.REASON_ENDED) AfterEndAnswer.ENDED else AfterEndAnswer.NO_ANSWER
        } catch (e: IOException) {
            Timber.d("BroadcastAfterEndCheck: tunnel silent after the end - ${e.javaClass.simpleName}")
            AfterEndAnswer.NO_ANSWER
        } finally {
            proxy.close()
        }
    }

    private fun answerOf(status: Int?, answered: Boolean): AfterEndAnswer = when {
        status == HTTP_NOT_FOUND || status == HTTP_GONE -> AfterEndAnswer.ENDED
        answered -> AfterEndAnswer.ALIVE
        else -> AfterEndAnswer.NO_ANSWER
    }

    private fun firstRequest(uri: URI, url: String): String =
        if (uri.scheme.equals("rtsp", ignoreCase = true)) {
            "DESCRIBE $url RTSP/1.0\r\nCSeq: 1\r\nAccept: application/sdp\r\n\r\n"
        } else {
            val path = uri.rawPath.orEmpty().ifEmpty { "/" } + uri.rawQuery?.let { "?$it" }.orEmpty()
            "GET $path HTTP/1.1\r\nHost: ${uri.rawAuthority}\r\nConnection: close\r\n\r\n"
        }

    private fun defaultPort(scheme: String?): Int = when (scheme?.lowercase(Locale.ROOT)) {
        "rtsp" -> RTSP_DEFAULT_PORT
        "https" -> HTTPS_DEFAULT_PORT
        else -> HTTP_DEFAULT_PORT
    }

    private companion object {
        const val LAN_TIMEOUT_MS = 1_500
        const val TUNNEL_TIMEOUT_MS = 5_000
        const val HTTP_DEFAULT_PORT = 80
        const val HTTPS_DEFAULT_PORT = 443
        const val RTSP_DEFAULT_PORT = 554
        const val STATUS_PARTS = 3
        const val HTTP_NOT_FOUND = 404
        const val HTTP_GONE = 410
        const val TUNNEL_SCHEME = "fmsx"
        const val TUNNEL_SEGMENTS = 4
    }
}
