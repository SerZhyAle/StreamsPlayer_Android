package com.sza.streamsplayer.wear.data.exchange

import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorDto
import com.sza.streamsplayer.data.broadcast.BroadcastEndpointDto
import com.sza.streamsplayer.data.exchange.BroadcastAfterEndCheck
import com.sza.streamsplayer.data.exchange.BroadcastDescriptorOrigin
import com.sza.streamsplayer.data.exchange.BroadcastEndpointResolver
import com.sza.streamsplayer.data.exchange.BroadcastEndpointTrust
import com.sza.streamsplayer.data.exchange.BroadcastOpenLog
import com.sza.streamsplayer.data.exchange.ExchangeConnector
import com.sza.streamsplayer.domain.player.AfterEndAnswer
import com.sza.streamsplayer.wear.domain.model.WearBroadcastPass
import com.sza.streamsplayer.wear.domain.model.WearNetworkChannelKind
import com.sza.streamsplayer.wear.domain.repository.WearNetworkChannelMonitor
import java.io.Closeable
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** Watch adapter for the same endpoint ordering, pin verification and proxies the phone uses. */
class WearBroadcastPlaybackResolver @Inject constructor(
    connector: ExchangeConnector,
    private val descriptors: WearBroadcastDescriptorStore,
    private val network: WearNetworkChannelMonitor,
) {
    val networkChanges = network.channel
    private val endpoints = BroadcastEndpointResolver(connector, object : BroadcastEndpointTrust {
        override fun getPinnedFingerprint(channelKey: String, hostPort: String): String? = null
        override suspend fun verifyOrPrompt(channelKey: String, hostPort: String, presentedFingerprint: String,
            promptUser: suspend (String) -> Boolean) = false
    }, supports = ::watchPlays,
        probeLan = true)

    // LIVE-BROADCAST item T: the one reconnect after a stop, asked of the endpoints the walk plays.
    private val afterEndCheck = BroadcastAfterEndCheck(connector, supports = ::watchPlays)

    private fun watchPlays(mode: String, transport: String): Boolean =
        mode == "AUDIO_ONLY" && transport in WATCH_TRANSPORTS

    /** Whether [descriptor] ended, answers or is silent after a stop; asked off the main thread. */
    suspend fun afterEnd(descriptor: BroadcastDescriptorDto): AfterEndAnswer =
        withContext(Dispatchers.IO) { afterEndCheck.check(descriptor) }

    suspend fun descriptor(url: String): BroadcastDescriptorDto? = descriptors.get(url)

    /**
     * [channelUrl] names the stored channel whose pass a protected descriptor answers with (S0098, LIVE-BROADCAST
     * item P). A protected broadcast plays only over the relay, with the Basic header inside the proxy's TLS: the
     * watch runs no Digest on a LAN endpoint, and no password is typed on the watch.
     */
    suspend fun resolve(
        descriptor: BroadcastDescriptorDto,
        startIndex: Int = 0,
        channelUrl: String = descriptor.url,
        // Where the descriptor came from, for the open line; null reads what the store kept beside [channelUrl].
        origin: BroadcastDescriptorOrigin? = null,
    ): BroadcastEndpointResolver.ResolvedPlayback? {
        val from = origin ?: BroadcastDescriptorOrigin.fromLabel(descriptors.originLabel(channelUrl))
        val pass = descriptor.auth?.let { auth ->
            if (!auth.isPasswordV1) refuseProtected(descriptor, from, startIndex, BroadcastOpenLog.REFUSED_AUTH_SCHEME)
            descriptor.credentials
                ?.takeIf { it.user.isNotBlank() && it.password.isNotEmpty() }
                ?.let { WearBroadcastPass(user = it.user, password = it.password) }
                ?: descriptors.pass(channelUrl)?.takeIf { it.user.isNotBlank() }
                ?: refuseProtected(descriptor, from, startIndex, BroadcastOpenLog.REFUSED_NO_PASS)
        }
        if (descriptor.schemaVersion != 1 || descriptor.mode != "AUDIO_ONLY") {
            BroadcastOpenLog.refused(descriptor, from, startIndex, BroadcastOpenLog.REFUSED_FORMAT)
            // LIVE-BROADCAST 1.1: a higher schema is the format-unsupported row; a video broadcast stays "unavailable".
            if (descriptor.schemaVersion > 1) throw WearBroadcastFormatUnsupportedException()
            throw IOException("Watch broadcast format is unsupported")
        }
        if (network.channel.value.kind !in setOf(WearNetworkChannelKind.WIFI, WearNetworkChannelKind.CELLULAR)) {
            BroadcastOpenLog.refused(descriptor, from, startIndex, BroadcastOpenLog.REFUSED_NETWORK)
            throw IOException("Watch broadcasts need the watch Wi-Fi or mobile network")
        }
        if (pass == null) return endpoints.resolveNext(descriptor, startIndex, origin = from)
        // Only the relay answers with the pass; the walk skips the other endpoints and the line keeps their places.
        val relay = { endpoint: BroadcastEndpointDto -> endpoint.transport.equals(TRANSPORT_RELAY, ignoreCase = true) }
        if (descriptor.getEffectiveEndpoints().none(relay)) {
            refuseProtected(descriptor, from, startIndex, BroadcastOpenLog.REFUSED_NO_RELAY)
        }
        val header = WearBroadcastPlaybackPairs.headerLine(pass)
        val resolved = endpoints.resolveNext(descriptor, startIndex, relayAuthorization = { header }, origin = from,
            admits = relay) ?: return null
        WearBroadcastPlaybackPairs.bind(resolved.playUrl, pass)
        return resolved.copy(closeableProxy = Closeable {
            resolved.closeableProxy?.close()
            WearBroadcastPlaybackPairs.bind(resolved.playUrl, null)
        })
    }

    private fun refuseProtected(
        descriptor: BroadcastDescriptorDto,
        origin: BroadcastDescriptorOrigin,
        startIndex: Int,
        reason: String,
    ): Nothing {
        BroadcastOpenLog.refused(descriptor, origin, startIndex, reason)
        throw WearProtectedBroadcastException()
    }

    private companion object {
        val WATCH_TRANSPORTS = setOf("HTTP", "RELAY", "TUNNEL")
        const val TRANSPORT_RELAY = "RELAY"
    }
}

/**
 * A protected broadcast the watch holds no pass for, or one it reaches only on the LAN (LIVE-BROADCAST item M):
 * never played without its pair; the screen says so.
 */
class WearProtectedBroadcastException : IOException("Watch holds no pass for this protected broadcast")

/** A descriptor of a higher `schemaVersion` (LIVE-BROADCAST 1.1): refused whole, with the format-unsupported row. */
class WearBroadcastFormatUnsupportedException : IOException("Watch broadcast schemaVersion is newer than supported")
