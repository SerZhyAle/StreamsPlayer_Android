package com.sza.streamsplayer.data.exchange

import com.sza.streamsplayer.broadcast.BroadcastMode
import com.sza.streamsplayer.data.broadcast.BroadcastAuthDto
import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorDto
import com.sza.streamsplayer.data.broadcast.BroadcastEndpointDto
import com.sza.streamsplayer.data.broadcast.BroadcastSealDto
import java.net.URI
import java.util.Locale
import java.util.concurrent.CancellationException

/**
 * Where a stored broadcast descriptor came from. The descriptor stores keep it beside the descriptor, so every open
 * of the broadcast names it - a retry and a reopened app included.
 */
enum class BroadcastDescriptorOrigin(val label: String) {
    /** A received link played without keeping a channel. */
    LINK("link"),

    /** A directory entry played without keeping a channel. */
    DIRECTORY("directory"),

    /** A broadcast cast to this device. */
    CAST("cast"),

    /** A kept channel. */
    KEPT("kept"),

    /** A broadcast the phone handed to the watch. */
    HANDOFF("handoff"),

    /** Saved by a build that kept no origin, or never saved. */
    UNRECORDED("unrecorded");

    companion object {
        /** The origin a stored [label] names; any other value is [UNRECORDED]. */
        fun fromLabel(label: String?): BroadcastDescriptorOrigin = entries.firstOrNull { it.label == label } ?: UNRECORDED
    }
}

/**
 * The one diagnostic line a broadcast open writes, on the phone and on the watch alike: the descriptor's shape and
 * what this call of the endpoint walk did with each endpoint, in the descriptor's own endpoint order.
 *
 * LIVE-BROADCAST items M and R, DEVICE-EXCHANGE 6.3: every value is an allowlisted token, a number or a short hash.
 * No URL, host, port, user, password, key, pin or clear broadcast id is written, and a descriptor member outside the
 * allowlist is written as `other`. The line goes through [ExchangeLog], whose sink only a debug build plants.
 */
object BroadcastOpenLog {
    // What one call of the walk did with an endpoint.
    const val PLAYED = "played"
    const val UNSUPPORTED = "unsupported"
    const val EXCLUDED = "excluded"
    const val EARLIER = "earlier"
    const val UNTRIED = "untried"
    const val ADDRESS = "address"
    const val TRANSPORT = "transport"
    const val SCHEME = "scheme"
    const val PORT = "port"
    const val SEALED_DIRECT = "sealed-direct"
    const val UNSEALED = "unsealed"
    const val SEAL_VERSION = "seal-version"
    const val NO_KEY = "no-key"
    const val NO_PIN = "no-pin"
    const val LEAF_REFUSED = "leaf-refused"
    const val TUNNEL_ADDRESS = "tunnel-address"
    const val UNREACHED = "unreached"
    const val CERTIFICATE_CHANGED = "certificate-changed"

    // Why a phone or watch adapter refused the open before the walk.
    const val REFUSED_AUTH_SCHEME = "auth-scheme"
    const val REFUSED_PASSWORD = "password-needed"
    const val REFUSED_NO_PASS = "no-pass"
    const val REFUSED_NO_RELAY = "no-relay"
    const val REFUSED_FORMAT = "format"
    const val REFUSED_NETWORK = "network"

    private const val ABSENT = "absent"
    private const val OTHER = "other"
    private val TRANSPORTS = setOf("HTTP", "RTSP", "RELAY", "TUNNEL")
    private val MODES = BroadcastMode.entries.map { it.name }.toSet()

    /** One call of the walk over [descriptor]: the verdict of each endpoint by its position in the descriptor. */
    internal class Walk(
        private val descriptor: BroadcastDescriptorDto,
        private val origin: BroadcastDescriptorOrigin,
        private val startIndex: Int,
        size: Int,
    ) {
        private val verdicts = arrayOfNulls<String>(size)
        private var result = "none"

        fun mark(position: Int, verdict: String) {
            if (position in verdicts.indices) verdicts[position] = verdict
        }

        fun played(position: Int, candidate: Int) {
            mark(position, BroadcastOpenLog.PLAYED)
            result = "played endpoint=$position candidate=$candidate"
        }

        fun failed(failure: Throwable) {
            result = if (failure is CancellationException) "cancelled"
            else "error:" + failure.javaClass.simpleName.ifEmpty { "Exception" }
        }

        fun write() = BroadcastOpenLog.emit(BroadcastOpenLog.line(descriptor, origin, startIndex, verdicts.toList(), result))
    }

    /** Writes the line of an open that a phone or watch adapter refused before the walk, for [reason]. */
    fun refused(descriptor: BroadcastDescriptorDto, origin: BroadcastDescriptorOrigin, startIndex: Int, reason: String) =
        emit(line(descriptor, origin, startIndex, null, "refused:$reason"))

    private fun emit(line: String) = ExchangeLog.i(line)

    /** [verdicts] is null for an open refused before the walk; a missing verdict is an endpoint the walk left untried. */
    internal fun line(
        descriptor: BroadcastDescriptorDto,
        origin: BroadcastDescriptorOrigin,
        startIndex: Int,
        verdicts: List<String?>?,
        result: String,
    ): String = try {
        buildString {
            append("Broadcast open: ").append(if (startIndex > 0) "retry from=$startIndex" else "open")
            append(" origin=").append(origin.label)
            append(" ref=").append(hashOf(descriptor.url))
            append(" schema=").append(descriptor.schemaVersion)
            append(" mode=").append(token(descriptor.mode, MODES))
            append(" auth=").append(authOf(descriptor.auth))
            append(" pending=").append(if (descriptor.pending != null) "yes" else "no")
            val endpoints = descriptor.getEffectiveEndpoints()
            append(" endpoints=").append(endpoints.size)
            endpoints.forEachIndexed { position, endpoint ->
                append(" | #").append(position).append(' ').append(shapeOf(endpoint))
                if (verdicts != null) append(" -> ").append(verdicts.getOrNull(position) ?: UNTRIED)
            }
            append(" | result=").append(result)
        }
    } catch (unreadable: RuntimeException) {
        // A descriptor Gson built without a required member; the line still says what happened, never what it held.
        "Broadcast open: shape unreadable (${unreadable.javaClass.simpleName}) origin=${origin.label} result=$result"
    }

    private fun shapeOf(endpoint: BroadcastEndpointDto?): String {
        if (endpoint == null) return ABSENT
        val parts = mutableListOf(token(endpoint.transport, TRANSPORTS), token(endpoint.mode, MODES))
        val seal = endpoint.seal
        if (seal == null) {
            parts += "seal=none"
        } else {
            parts += if (seal.isKnown) "seal=v${BroadcastSealDto.VERSION}" else "seal=unknown"
            parts += "key=" + heldOf(seal.key)
            parts += "pin=" + heldOf(seal.pin)
        }
        broadcastIdOf(endpoint)?.let { parts += "bid=" + ExchangeTunnelProxy.hashId(it) }
        return parts.joinToString(" ")
    }

    // The broadcast id rides the path of a relay (`/v2/b/<id>/stream`) or a tunnel (`/b/<id>/<scheme>`) address; it is a
    // capability (DEVICE-EXCHANGE 6.3), so only its hash is written - the same hash the cast lines write.
    private fun broadcastIdOf(endpoint: BroadcastEndpointDto): String? {
        val path = runCatching { URI(endpoint.url).rawPath }.getOrNull() ?: return null
        val id = when (token(endpoint.transport, TRANSPORTS)) {
            "RELAY" -> path.substringAfter("/v2/b/", "").substringBefore('/')
            "TUNNEL" -> path.split('/').getOrNull(2)
            else -> null
        }
        return id?.takeIf { it.isNotBlank() }
    }

    private fun authOf(auth: BroadcastAuthDto?): String {
        if (auth == null) return "none"
        val scheme: Any? = auth.scheme
        return if (scheme == BroadcastAuthDto.SCHEME_PASSWORD_V1) BroadcastAuthDto.SCHEME_PASSWORD_V1 else OTHER
    }

    private fun heldOf(secret: String?): String = if (secret.isNullOrBlank()) "none" else "held"

    // Gson leaves a member it did not find null whatever its Kotlin type says, so every value is read as nullable.
    private fun token(value: Any?, allowed: Set<String>): String {
        val text = value as? String ?: return ABSENT
        val upper = text.uppercase(Locale.ROOT)
        return if (upper in allowed) upper else OTHER
    }

    private fun hashOf(value: Any?): String = (value as? String)?.let { ExchangeTunnelProxy.hashId(it) } ?: ABSENT
}
