package com.sza.streamsplayer.data.util

import java.net.URI
import java.util.Locale

/**
 * S1511: turns a channel address into the stable key the quality memory is filed under.
 *
 * The memory is keyed by address rather than by the catalog row id (strategic ADR-5) because the id is
 * reissued whenever the same channel is removed and re-imported, which the stream catalog does regularly -
 * an id-keyed record would silently reset exactly when it is worth the most.
 *
 * Only the parts a server treats case-insensitively are folded: scheme and host. Path, query and fragment
 * keep their case, because a stream path is frequently case-sensitive and two rungs of the same channel can
 * differ by nothing else. An address that cannot be parsed as a URI is returned trimmed, so an odd source
 * still gets a key of its own instead of colliding with every other unparsable address.
 */
object StreamUrlNormalizer {

    fun normalize(url: String): String {
        val trimmed = url.trim()
        val parsed = runCatching { URI(trimmed) }.getOrNull()
        val scheme = parsed?.scheme
        val host = parsed?.host
        return if (parsed == null || scheme == null || host == null) {
            dropTrailingSlash(trimmed)
        } else {
            rebuild(parsed, scheme, host, preserveNonRootPath = false)
        }
    }

    /**
     * USER-PLAYLIST 0.14 section 11: derives the private comparison key for playlist import and
     * storage deduplication while leaving [normalize] untouched for `stream_quality_memory` and
     * [StreamChannelIdentity].
     *
     * - Trims surrounding whitespace; unparsed values (missing scheme or host) keep their trimmed spelling.
     * - Folds only scheme and host case, and elides the explicit default port (HTTP 80, HTTPS 443, RTSP 554).
     * - Maps an empty path and `/` at the origin to the same key only for `http` and `https`.
     * - Preserves userinfo, non-root paths (including trailing slashes), path case, percent escapes,
     *   query and fragment verbatim, including their delimiters.
     */
    fun playlistKey(url: String): String {
        val trimmed = url.trim()
        val parsed = runCatching { URI(trimmed) }.getOrNull()
        val scheme = parsed?.scheme
        val host = parsed?.host
        return if (parsed == null || scheme == null || host == null) {
            trimmed
        } else {
            rebuild(parsed, scheme, host, preserveNonRootPath = true)
        }
    }

    private fun rebuild(
        uri: URI,
        scheme: String,
        host: String,
        preserveNonRootPath: Boolean,
    ): String {
        val lowerScheme = scheme.lowercase(Locale.ROOT)
        val userInfo = uri.rawUserInfo?.let { "$it@" }.orEmpty()
        val port = uri.port
        val portPart = if (port < 0 || port == defaultPortOf(lowerScheme)) "" else ":$port"
        val rawPath = uri.rawPath.orEmpty()
        val path = if (preserveNonRootPath) {
            if (lowerScheme in WEB_SCHEMES && rawPath.isEmpty()) "/" else rawPath
        } else {
            dropTrailingSlash(rawPath)
        }
        val query = uri.rawQuery?.let { "?$it" }.orEmpty()
        val fragment = uri.rawFragment?.let { "#$it" }.orEmpty()
        return lowerScheme + "://" + userInfo + host.lowercase(Locale.ROOT) + portPart + path + query + fragment
    }

    private fun defaultPortOf(lowerScheme: String): Int = when (lowerScheme) {
        "http" -> HTTP_DEFAULT_PORT
        "https" -> HTTPS_DEFAULT_PORT
        "rtsp" -> RTSP_DEFAULT_PORT
        else -> NO_DEFAULT_PORT
    }

    private fun dropTrailingSlash(value: String): String = value.removeSuffix("/")

    private val WEB_SCHEMES = setOf("http", "https")
    private const val HTTP_DEFAULT_PORT = 80
    private const val HTTPS_DEFAULT_PORT = 443
    private const val RTSP_DEFAULT_PORT = 554
    private const val NO_DEFAULT_PORT = -1
}
