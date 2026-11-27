package com.sza.streamsplayer.domain.usecase.streams

import com.sza.streamsplayer.core.util.rethrowIfCancellation
import com.sza.streamsplayer.data.local.db.StreamSourceEntity
import com.sza.streamsplayer.data.repository.M3uPlaylistParser
import com.sza.streamsplayer.data.repository.StreamSourceRepository
import com.sza.streamsplayer.data.util.StreamUrlNormalizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.util.UUID
import java.net.URI
import java.util.concurrent.TimeUnit
import javax.inject.Inject

class ImportStreamPlaylistUseCase @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val parser: M3uPlaylistParser,
    private val classifier: StreamMediaKindClassifier,
    private val repository: StreamSourceRepository,
) {
    suspend operator fun invoke(listUrl: String): ImportResult = withContext(Dispatchers.IO) {
        val body = try {
            download(listUrl)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            Timber.w(e, "Stream playlist import failed: download error for %s", listUrl)
            return@withContext ImportResult.Failure(failureReasonOf(e))
        }

        // USER-PLAYLIST 0.10 section 6 item A: the JSON carrier is optional and not read here, and the
        // M3U parser would take every non-comment JSON line for a stream URL, so it is refused whole.
        if (isJsonPlaylist(listUrl, body)) {
            Timber.w("Stream playlist import refused: JSON playlist carrier at %s", listUrl)
            return@withContext ImportResult.UnsupportedFormat
        }
        if (parser.isHlsManifest(body)) return@withContext ImportResult.HlsManifest

        val entries = try {
            parser.parse(body)
        } catch (e: Exception) {
            Timber.w(e, "Stream playlist import failed: parse error for %s", listUrl)
            return@withContext ImportResult.Failure(FailureReason.UNREADABLE)
        }

        if (entries.isEmpty()) return@withContext ImportResult.Empty

        val now = System.currentTimeMillis()
        val seenKeys = HashSet<String>()
        var skipped = 0
        val sources = entries.mapNotNull { entry ->
            val suppliedUrl = entry.url.trim()
            val key = StreamUrlNormalizer.playlistKey(suppliedUrl)
            val valid = classifier.isSupportedScheme(suppliedUrl) &&
                runCatching { URI(suppliedUrl).host != null }.getOrDefault(false)
            if (!valid || !seenKeys.add(key)) {
                skipped++
                return@mapNotNull null
            }
            StreamSourceEntity(
                id = UUID.randomUUID().toString(),
                url = suppliedUrl,
                title = entry.title,
                mediaKind = classifier.classify(suppliedUrl),
                sourceOrigin = "IMPORTED",
                sortIndex = 0,
                addedAt = now
            )
        }
        // A text file that is not a playlist parses into lines that are all refused as URLs; reporting
        // it as a success with 0 channels would hide that nothing usable was found.
        if (sources.isEmpty()) return@withContext ImportResult.Empty
        val inserted = repository.addAllIgnoringDuplicates(sources)
        ImportResult.Success(inserted, duplicate = sources.size - inserted, skipped = skipped)
    }

    /**
     * The URL is user-typed, so it may be a large media file or a live stream that never reaches EOF.
     * The shared client has no call deadline, hence the derived one; the body is read under a byte cap,
     * and cancellation is checked per chunk because the blocking read does not observe it on its own.
     */
    private suspend fun download(listUrl: String): String {
        val request = try {
            Request.Builder().url(listUrl).build()
        } catch (e: IllegalArgumentException) {
            throw PlaylistRefusal(FailureReason.INVALID_ADDRESS, "not a http(s) address", e)
        }
        val client = okHttpClient.newBuilder()
            .callTimeout(PLAYLIST_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw PlaylistRefusal(httpFailureReason(response.code), "HTTP ${response.code}")
            }
            val body = response.body ?: throw PlaylistRefusal(FailureReason.UNREADABLE, "empty response body")
            describedMedia(response)?.let {
                throw PlaylistRefusal(FailureReason.MEDIA_STREAM, "the address serves media ($it), not a playlist")
            }
            return readCapped(body)
        }
    }

    private fun httpFailureReason(code: Int): FailureReason =
        if (code == HTTP_NOT_FOUND || code == HTTP_GONE) FailureReason.NOT_FOUND else FailureReason.SERVER_ERROR

    /** What the user is told is chosen here from the failure's kind; the exception's text stays in the log. */
    private fun failureReasonOf(e: Exception): FailureReason = when (e) {
        is PlaylistRefusal -> e.reason
        // SocketTimeoutException and OkHttp's call deadline both surface as an InterruptedIOException.
        is InterruptedIOException -> FailureReason.TIMED_OUT
        is IOException -> FailureReason.UNREACHABLE
        else -> FailureReason.UNREADABLE
    }

    private suspend fun readCapped(body: ResponseBody): String {
        val stream = body.byteStream()
        val buffer = ByteArray(READ_CHUNK_BYTES)
        val out = ByteArrayOutputStream()
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = stream.read(buffer)
            if (read == -1) break
            if (out.size() + read > MAX_PLAYLIST_BYTES) {
                throw PlaylistRefusal(
                    FailureReason.TOO_LARGE,
                    "playlist exceeds the ${MAX_PLAYLIST_BYTES / BYTES_PER_MIB} MiB cap",
                )
            }
            out.write(buffer, 0, read)
        }
        // Re-wrapping keeps ResponseBody.string()'s charset and BOM handling for the capped bytes.
        return out.toByteArray().toResponseBody(body.contentType()).string()
    }

    /**
     * USER-PLAYLIST 0.11 section 8 item 3: the head alone shows a media stream - an Icecast/Shoutcast
     * station announces itself with `icy-` headers, or the type is in the audio or video family but not one of
     * the playlist types those families also register. Only positive evidence refuses: a missing or
     * generic type (`text/plain`, `application/octet-stream`) is common for real playlists on static
     * hosting, so it is read and left to the cap and the parser. Returns what the refusal names, or null.
     */
    private fun describedMedia(response: Response): String? {
        if (response.headers.names().any { it.startsWith(ICY_HEADER_PREFIX, ignoreCase = true) }) {
            return "a live stream"
        }
        val mediaType = response.body?.contentType()?.let { "${it.type}/${it.subtype}".lowercase() }
        return mediaType?.takeIf { type ->
            val isMediaFamily = type.startsWith("audio/") || type.startsWith("video/")
            isMediaFamily && PLAYLIST_TYPE_MARKERS.none { type.contains(it) }
        }
    }

    private fun isJsonPlaylist(listUrl: String, body: String): Boolean {
        val path = listUrl.substringBefore('#').substringBefore('?')
        if (path.endsWith(JSON_EXTENSION, ignoreCase = true)) return true
        val firstChar = body.trimStart(BYTE_ORDER_MARK, ' ', '\t', '\r', '\n').firstOrNull()
        return firstChar == '{' || firstChar == '['
    }

    sealed interface ImportResult {
        data class Success(val inserted: Int, val duplicate: Int = 0, val skipped: Int = 0) : ImportResult
        data object Empty : ImportResult
        data object HlsManifest : ImportResult
        data object UnsupportedFormat : ImportResult
        data class Failure(val reason: FailureReason) : ImportResult
    }

    /**
     * Why an import did not run, as a kind the screen can word in the user's language. The use case never
     * hands out exception text: it carries addresses, ports and English that the user cannot act on.
     */
    enum class FailureReason {
        INVALID_ADDRESS,
        UNREACHABLE,
        TIMED_OUT,
        NOT_FOUND,
        SERVER_ERROR,
        TOO_LARGE,
        MEDIA_STREAM,
        UNREADABLE,
    }

    /** A refusal the use case itself raised: [message] is for the log, [reason] is what the user is told. */
    private class PlaylistRefusal(
        val reason: FailureReason,
        message: String,
        cause: Throwable? = null,
    ) : Exception(message, cause)

    internal companion object {
        private const val BYTES_PER_MIB = 1024 * 1024
        private const val READ_CHUNK_BYTES = 8 * 1024
        private const val JSON_EXTENSION = ".json"
        private const val ICY_HEADER_PREFIX = "icy-"
        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_GONE = 410

        // mpegurl covers audio/x-mpegurl, audio/mpegurl and application/vnd.apple.mpegurl; scpls is PLS;
        // the x-ms-* trio are the Windows Media redirector lists a station link can also return.
        private val PLAYLIST_TYPE_MARKERS = listOf("mpegurl", "scpls", "x-ms-asf", "x-ms-wax", "x-ms-wvx")
        private const val BYTE_ORDER_MARK = '\uFEFF'

        // USER-PLAYLIST section 8 item 1: bound the whole input before persistence.
        const val MAX_PLAYLIST_BYTES = 32 * BYTES_PER_MIB

        // Finite on purpose: a host that trickles bytes resets the read timeout on every chunk.
        private const val PLAYLIST_CALL_TIMEOUT_SECONDS = 120L
    }
}
