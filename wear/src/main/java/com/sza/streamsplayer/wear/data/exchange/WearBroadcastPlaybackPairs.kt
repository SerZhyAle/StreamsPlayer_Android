package com.sza.streamsplayer.wear.data.exchange

import com.sza.streamsplayer.wear.domain.model.WearBroadcastPass
import java.net.URI
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * S0098: the pass a handed-off protected broadcast answers the relay with (LIVE-BROADCAST items M and P), bound to
 * the loopback address its relay proxy plays on and read by the watch's HTTP data source, which Hilt does not build.
 * Memory only and loopback only: the password never enters a played, logged or shown URL, and the Basic header
 * leaves the watch only inside the proxy's TLS to the relay.
 */
object WearBroadcastPlaybackPairs {

    private val byAuthority = ConcurrentHashMap<String, WearBroadcastPass>()

    /** Binds [pass] to [url]'s host and port when that host is the loopback address, or unbinds it when null. */
    fun bind(url: String, pass: WearBroadcastPass?) {
        val authority = loopbackAuthorityOf(url) ?: return
        if (pass == null) byAuthority.remove(authority) else byAuthority[authority] = pass
    }

    /** The `Authorization` value for [url], or null when no pass is bound there. */
    fun basicFor(url: String): String? = loopbackAuthorityOf(url)?.let(byAuthority::get)?.let(::basic)

    /** The complete header line a sealed relay proxy sends for [pass]. */
    fun headerLine(pass: WearBroadcastPass): String = "$HEADER_AUTHORIZATION: ${basic(pass)}"

    private fun basic(pass: WearBroadcastPass): String =
        "Basic " + Base64.getEncoder().encodeToString("${pass.user}:${pass.password}".toByteArray(Charsets.UTF_8))

    private fun loopbackAuthorityOf(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        val host = uri.host?.lowercase()?.takeIf { it == LOOPBACK_V4 || it == LOOPBACK_NAME } ?: return null
        return "$host:${uri.port}"
    }

    private const val HEADER_AUTHORIZATION = "Authorization"
    private const val LOOPBACK_V4 = "127.0.0.1"
    private const val LOOPBACK_NAME = "localhost"
}
