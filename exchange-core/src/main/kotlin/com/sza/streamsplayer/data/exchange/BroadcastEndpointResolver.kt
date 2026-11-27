package com.sza.streamsplayer.data.exchange

import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorDto
import com.sza.streamsplayer.data.broadcast.BroadcastEndpointDto
import com.sza.streamsplayer.data.broadcast.BroadcastSealDto
import com.sza.streamsplayer.data.security.e2e.E2eBytes
import com.sza.streamsplayer.data.security.e2e.E2eRelayRecords
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.IOException
import java.net.URI
import com.sza.streamsplayer.data.exchange.ExchangeLog as Timber

interface BroadcastEndpointTrust {
    fun getPinnedFingerprint(channelKey: String, hostPort: String): String?
    suspend fun verifyOrPrompt(channelKey: String, hostPort: String, presentedFingerprint: String,
        promptUser: suspend (String) -> Boolean): Boolean
}

/** Extracted S0020 endpoint/trust algorithm, shared by phone and watch. */
class BroadcastEndpointResolver(
    private val connector: ExchangeConnector,
    private val trustStore: BroadcastEndpointTrust,
    private val supports: (String, String) -> Boolean = ExchangeReceiverDeclaration::canPlay,
    private val probeLan: Boolean = false,
) {
    data class ResolvedPlayback(
        val playUrl: String,
        val transport: String,
        val mode: String,
        val targetLatencyMs: Long,
        val isRtspTcp: Boolean,
        val closeableProxy: Closeable? = null,
        val candidateIndex: Int,
    )

    fun filterSupportedEndpoints(endpoints: List<BroadcastEndpointDto>) =
        endpoints.filter { supports(it.mode, it.transport) }

    /** Why [resolveNext] found nothing for [descriptor]: which route needed what (S0042). */
    fun refusalOf(descriptor: BroadcastDescriptorDto): BroadcastRouteRefusal =
        BroadcastRouteRefusal.of(filterSupportedEndpoints(descriptor.getEffectiveEndpoints()))

    suspend fun resolveNext(descriptor: BroadcastDescriptorDto, startIndex: Int = 0,
        promptUserForCert: suspend (String, String) -> Boolean = { _, _ -> false },
        // S0098: the complete Authorization line a sealed relay sends for a protected broadcast (LIVE-BROADCAST
        // item M); a plain relay carries the player's own header through its loopback proxy instead.
        relayAuthorization: () -> String? = { null },
        // Named on the one open line (BroadcastOpenLog): where the stored descriptor came from.
        origin: BroadcastDescriptorOrigin = BroadcastDescriptorOrigin.UNRECORDED,
        // The endpoints a caller lets the walk try besides the supported ones; the line keeps the descriptor's order.
        admits: (BroadcastEndpointDto) -> Boolean = { true }): ResolvedPlayback? {
        val all = descriptor.getEffectiveEndpoints()
        val walk = BroadcastOpenLog.Walk(descriptor, origin, startIndex, all.size)
        val positions = all.indices.filter { position ->
            val endpoint = all[position]
            when {
                !supports(endpoint.mode, endpoint.transport) -> false.also { walk.mark(position, BroadcastOpenLog.UNSUPPORTED) }
                !admits(endpoint) -> false.also { walk.mark(position, BroadcastOpenLog.EXCLUDED) }
                else -> true
            }
        }
        val first = startIndex.coerceAtLeast(0)
        positions.take(first).forEach { walk.mark(it, BroadcastOpenLog.EARLIER) }
        try {
            for (index in first until positions.size) {
                val position = positions[index]
                val resolved = try {
                    resolve(descriptor, all[position], index, promptUserForCert, relayAuthorization) { walk.mark(position, it) }
                } catch (changed: ExchangeCertificateChangedException) {
                    walk.mark(position, BroadcastOpenLog.CERTIFICATE_CHANGED)
                    throw changed
                } catch (_: IOException) {
                    walk.mark(position, BroadcastOpenLog.UNREACHED)
                    null
                }
                if (resolved != null) {
                    walk.played(position, index)
                    return resolved
                }
            }
            return null
        } catch (failure: Throwable) {
            walk.failed(failure)
            throw failure
        } finally {
            walk.write()
        }
    }

    private suspend fun resolve(
        descriptor: BroadcastDescriptorDto,
        endpoint: BroadcastEndpointDto,
        index: Int,
        prompt: suspend (String, String) -> Boolean,
        relayAuthorization: () -> String?,
        refuse: (String) -> Unit,
    ): ResolvedPlayback? {
        val uri = runCatching { URI(endpoint.url) }.getOrNull() ?: return refused(refuse, BroadcastOpenLog.ADDRESS)
        if (uri.host.isNullOrBlank() || uri.rawUserInfo != null || uri.fragment != null) {
            return refused(refuse, BroadcastOpenLog.ADDRESS)
        }
        val transport = endpoint.transport.uppercase()
        val schemes = when (transport) {
            "HTTP" -> setOf("http", "https")
            "RTSP" -> setOf("rtsp")
            "RELAY" -> setOf("https")
            "TUNNEL" -> setOf("fmsx")
            else -> return refused(refuse, BroadcastOpenLog.TRANSPORT)
        }
        if (uri.scheme?.lowercase() !in schemes) return refused(refuse, BroadcastOpenLog.SCHEME)
        if (!sealAdmits(transport, endpoint.seal)) {
            Timber.d("S0032: route transport=$transport refused, seal known=${endpoint.seal?.isKnown} keyed=${endpoint.seal?.key != null}")
            return refused(refuse, sealRefusal(transport, endpoint.seal))
        }
        if (probeLan && transport == "HTTP") {
            withContext(Dispatchers.IO) {
                java.net.Socket().use { it.connect(java.net.InetSocketAddress(uri.host, uri.port.takeIf { it != -1 }
                    ?: if (uri.scheme == "https") 443 else 80), 1_500) }
            }
        }
        var playUrl = endpoint.url
        var proxy: Closeable? = null
        var rtsp = transport == "RTSP"
        if (transport == "RELAY" || transport == "TUNNEL") {
            val port = uri.port.takeIf { it != -1 } ?: 443
            if (port !in 1..65535) return refused(refuse, BroadcastOpenLog.PORT)
            val host = uri.host.removeSurrounding("[", "]")
            val hostPort = "$host:$port"
            val channel = descriptor.sourceId?.takeIf(String::isNotBlank) ?: descriptor.url
            val anchor = endpoint.certFingerprint?.takeIf(String::isNotBlank)
            val stored = trustStore.getPinnedFingerprint(channel, hostPort)
            if (stored != null && anchor != null && stored != anchor) {
                throw ExchangeCertificateChangedException(stored, anchor)
            }
            var pin = stored ?: anchor
            // No hello or credentials: the connector closes a refused socket and exposes its leaf.
            try {
                withContext(Dispatchers.IO) { connector.connect(host, port, pin).use { } }
            } catch (e: ExchangeCertificateUntrustedException) {
                if (!trustStore.verifyOrPrompt(channel, hostPort, e.presented) { prompt(it, hostPort) }) {
                    return refused(refuse, BroadcastOpenLog.LEAF_REFUSED)
                }
                pin = e.presented
            }
            if (transport == "RELAY" && pin != null) {
                val groupKey = groupKeyOf(endpoint.seal) ?: return refused(refuse, BroadcastOpenLog.NO_KEY)
                val bId = uri.rawPath?.substringAfter("/v2/b/")?.substringBefore("/stream") ?: channel
                val relay = SealedRelayProxy(
                    label = channel,
                    path = uri.rawPath ?: "/",
                    host = host,
                    broadcastId = bId,
                    groupKey = groupKey,
                    authorization = relayAuthorization,
                    opener = { connector.connect(host, port, pin) },
                )
                try {
                    relay.start()
                    playUrl = relay.rewriteUrl(endpoint.url)
                    proxy = relay
                } catch (e: Exception) {
                    relay.close()
                    throw e
                }
            } else if (transport == "TUNNEL") {
                val parts = parseFmsxUrl(endpoint.url) ?: return refused(refuse, BroadcastOpenLog.TUNNEL_ADDRESS)
                val inner = endpoint.inner?.let { runCatching { URI(it) }.getOrNull() }
                    ?: return refused(refuse, BroadcastOpenLog.TUNNEL_ADDRESS)
                if (inner.scheme != parts.scheme || inner.host.isNullOrBlank() || inner.rawUserInfo != null) {
                    return refused(refuse, BroadcastOpenLog.TUNNEL_ADDRESS)
                }
                val tunnelPin = endpoint.seal?.pin?.trim()?.takeIf(String::isNotEmpty)
                    ?: return refused(refuse, BroadcastOpenLog.NO_PIN)
                val tunnel = ExchangeTunnelProxy(connector, host, port, parts.broadcastId, parts.scheme, pin, tunnelPin)
                try {
                    tunnel.startForwarder()
                    playUrl = tunnel.rewriteUrl(inner.toASCIIString())
                    proxy = tunnel
                    rtsp = parts.scheme == "rtsp"
                } catch (e: Exception) {
                    tunnel.close()
                    throw e
                }
            }
        }
        return ResolvedPlayback(playUrl, transport, endpoint.mode,
            (endpoint.targetLatencyMs ?: descriptor.targetLatencyMs ?: when (transport) {
                "HTTP" -> 1000L
                "RTSP" -> 200L
                else -> 2000L
            }).coerceAtLeast(1L), rtsp, proxy, index)
    }

    // DEVICE-EXCHANGE 27 item DP, carried from FastMediaSorter's BroadcastExchangeEndpoint.parse (S4675): a route
    // through the server plays only sealed, with a seal of a known version and its key or pin; a direct route never
    // carries a seal. Nothing falls back to clear bytes through the server, a lost or absent key included.
    private fun sealAdmits(transport: String, seal: BroadcastSealDto?): Boolean = when (transport) {
        "HTTP", "RTSP" -> seal == null
        "RELAY" -> seal?.isKnown == true && groupKeyOf(seal) != null
        "TUNNEL" -> seal?.isKnown == true && !seal.pin.isNullOrBlank()
        else -> false
    }

    // Which part of the same rule refused the route, for the open line.
    private fun sealRefusal(transport: String, seal: BroadcastSealDto?): String = when {
        transport == "HTTP" || transport == "RTSP" -> BroadcastOpenLog.SEALED_DIRECT
        seal == null -> BroadcastOpenLog.UNSEALED
        !seal.isKnown -> BroadcastOpenLog.SEAL_VERSION
        transport == "RELAY" -> BroadcastOpenLog.NO_KEY
        else -> BroadcastOpenLog.NO_PIN
    }

    private fun refused(refuse: (String) -> Unit, reason: String): ResolvedPlayback? {
        refuse(reason)
        return null
    }

    private fun groupKeyOf(seal: BroadcastSealDto?): ByteArray? = seal?.key
        ?.let { runCatching { E2eBytes.fromB64url(it) }.getOrNull() }
        ?.takeIf { it.size == E2eRelayRecords.GROUP_KEY_LENGTH }

    data class FmsxParts(val host: String, val port: Int, val broadcastId: String, val scheme: String)

    fun parseFmsxUrl(raw: String): FmsxParts? {
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        if (uri.scheme != "fmsx" || uri.host.isNullOrBlank() || uri.rawUserInfo != null ||
            uri.rawQuery != null || uri.rawFragment != null) return null
        val segments = uri.rawPath?.split('/') ?: return null
        if (segments.size != 4 || segments[0] != "" || segments[1] != "b" ||
            segments[2].isBlank() || segments[3] !in setOf("http", "rtsp")) return null
        val port = if (uri.port == -1) 443 else uri.port
        if (port !in 1..65535) return null
        return FmsxParts(uri.host.removeSurrounding("[", "]"), port, segments[2], segments[3])
    }
}
