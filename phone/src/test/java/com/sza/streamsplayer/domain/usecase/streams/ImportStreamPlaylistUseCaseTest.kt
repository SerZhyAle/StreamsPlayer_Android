package com.sza.streamsplayer.domain.usecase.streams

import com.sza.streamsplayer.data.repository.M3uPlaylistParser
import com.sza.streamsplayer.data.repository.StreamSourceRepository
import com.sza.streamsplayer.data.local.db.StreamSourceEntity
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class ImportStreamPlaylistUseCaseTest {

    private val repository: StreamSourceRepository = mockk(relaxed = true)

    private fun useCaseServing(
        body: ByteArray,
        contentType: String = "audio/x-mpegurl",
        headers: Map<String, String> = emptyMap(),
        code: Int = HTTP_OK,
        failure: IOException? = null,
    ): ImportStreamPlaylistUseCase {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                if (failure != null) throw failure
                val response = Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("status $code")
                    .body(body.toResponseBody(contentType.toMediaType()))
                headers.forEach { (name, value) -> response.header(name, value) }
                response.build()
            }
            .build()
        return ImportStreamPlaylistUseCase(
            okHttpClient = client,
            parser = M3uPlaylistParser(),
            classifier = StreamMediaKindClassifier(),
            repository = repository,
        )
    }

    @Test
    fun `a body over the cap fails with a named reason and writes nothing`() = runTest {
        val oversized = ByteArray(ImportStreamPlaylistUseCase.MAX_PLAYLIST_BYTES + 1) { 'a'.code.toByte() }

        val result = useCaseServing(oversized)(PLAYLIST_URL)

        assertFailure(result, ImportStreamPlaylistUseCase.FailureReason.TOO_LARGE)
    }

    @Test
    fun `a not-found answer fails with the not-found reason and writes nothing`() = runTest {
        listOf(404, 410).forEach { code ->
            assertFailure(
                useCaseServing("gone".toByteArray(), code = code)(PLAYLIST_URL),
                ImportStreamPlaylistUseCase.FailureReason.NOT_FOUND,
            )
        }
    }

    @Test
    fun `any other error answer fails with the server-error reason and writes nothing`() = runTest {
        listOf(401, 403, 500, 503).forEach { code ->
            assertFailure(
                useCaseServing("nope".toByteArray(), code = code)(PLAYLIST_URL),
                ImportStreamPlaylistUseCase.FailureReason.SERVER_ERROR,
            )
        }
    }

    @Test
    fun `a connect timeout fails with the timed-out reason and carries no network text`() = runTest {
        val timeout = SocketTimeoutException("failed to connect to /192.0.2.1 (port 80) from /10.0.2.15 (port 54724) after 15000ms")

        val result = useCaseServing(ByteArray(0), failure = timeout)(PLAYLIST_URL)

        assertFailure(result, ImportStreamPlaylistUseCase.FailureReason.TIMED_OUT)
        assertEquals("the result names a kind, never the exception text", "Failure(reason=TIMED_OUT)", result.toString())
    }

    @Test
    fun `the call deadline fails with the timed-out reason`() = runTest {
        val result = useCaseServing(ByteArray(0), failure = InterruptedIOException("timeout"))(PLAYLIST_URL)

        assertFailure(result, ImportStreamPlaylistUseCase.FailureReason.TIMED_OUT)
    }

    @Test
    fun `an unreachable host fails with the unreachable reason`() = runTest {
        listOf(UnknownHostException("lists.example"), ConnectException("Connection refused")).forEach { failure ->
            assertFailure(
                useCaseServing(ByteArray(0), failure = failure)(PLAYLIST_URL),
                ImportStreamPlaylistUseCase.FailureReason.UNREACHABLE,
            )
        }
    }

    @Test
    fun `text that is not a web address fails with the invalid-address reason`() = runTest {
        assertFailure(
            useCaseServing(ByteArray(0))("not a link"),
            ImportStreamPlaylistUseCase.FailureReason.INVALID_ADDRESS,
        )
    }

    @Test
    fun `a file whose lines are all refused as URLs is empty, not a zero-channel success`() = runTest {
        val notAPlaylist = "<html>\n<body>Not found</body>\nrelative/live.m3u8\nftp://radio.example/live\n".toByteArray()

        val result = useCaseServing(notAPlaylist, contentType = "text/html")(PLAYLIST_URL)

        assertEquals(ImportStreamPlaylistUseCase.ImportResult.Empty, result)
        coVerify(exactly = 0) { repository.addAllIgnoringDuplicates(any()) }
    }

    @Test
    fun `a body under the cap is parsed and imported`() = runTest {
        coEvery { repository.addAllIgnoringDuplicates(any()) } answers { firstArg<List<*>>().size }
        val playlist = "#EXTM3U\n#EXTINF:-1,Radio One\nhttp://radio.example/one\n".toByteArray()

        val result = useCaseServing(playlist)(PLAYLIST_URL)

        assertEquals(ImportStreamPlaylistUseCase.ImportResult.Success(1), result)
    }

    @Test
    fun `invalid URLs and normalized in-file duplicates are skipped and existing duplicates counted`() = runTest {
        var imported = emptyList<StreamSourceEntity>()
        coEvery { repository.addAllIgnoringDuplicates(any()) } answers {
            imported = firstArg()
            1
        }
        val playlist = """
            #EXTM3U
            #EXTINF:-1,First title
            HTTP://Radio.Example:80/live
            #EXTINF:-1,Second title
            http://radio.example/live
            ftp://radio.example/live
            file:///storage/live.mp3
            relative/live.m3u8
            https://
            https://radio.example/with a space
            https://radio.example/Live
        """.trimIndent().toByteArray()

        val result = useCaseServing(playlist)(PLAYLIST_URL)

        assertEquals(ImportStreamPlaylistUseCase.ImportResult.Success(1, duplicate = 1, skipped = 6), result)
        assertEquals(listOf("HTTP://Radio.Example:80/live", "https://radio.example/Live"), imported.map { it.url })
        assertEquals("First title", imported.first().title)
    }

    @Test
    fun `014 playlist import preserves supplied spelling and distinguishes scheme, trailing slash, case, query, fragment and userinfo`() = runTest {
        var imported = emptyList<StreamSourceEntity>()
        coEvery { repository.addAllIgnoringDuplicates(any()) } answers {
            imported = firstArg()
            imported.size
        }
        val expectedUrls = listOf(
            "HTTP://EXAMPLE.test:80",
            "https://example.test/",
            "http://example.test/live",
            "http://example.test/live/",
            "http://example.test/Live",
            "http://example.test/live?a=1&b=2",
            "http://example.test/live?b=2&a=1",
            "http://example.test/live?A=1&b=2",
            "http://example.test/live#One",
            "http://example.test/live#two",
            "http://User@example.test/live",
            "http://user@example.test/live",
            "rtsp://example.test",
            "rtsp://example.test/",
        )
        val playlist = buildString {
            appendLine("#EXTM3U")
            expectedUrls.forEach { appendLine(it) }
            // Equivalent to HTTP://EXAMPLE.test:80 under USER-PLAYLIST 0.14 section 11 -> skipped.
            appendLine("http://example.test/")
        }.toByteArray()

        val result = useCaseServing(playlist)(PLAYLIST_URL)

        assertEquals(
            ImportStreamPlaylistUseCase.ImportResult.Success(
                inserted = expectedUrls.size,
                duplicate = 0,
                skipped = 1,
            ),
            result,
        )
        assertEquals(expectedUrls, imported.map { it.url })
    }

    @Test
    fun `014 playlist import counts first equivalent occurrence as duplicate and later in-file spelling as skipped`() = runTest {
        var passed = emptyList<StreamSourceEntity>()
        coEvery { repository.addAllIgnoringDuplicates(any()) } answers {
            passed = firstArg()
            0
        }
        val playlist = """
            #EXTM3U
            #EXTINF:-1,New title
            HTTP://EXAMPLE.test:80
            #EXTINF:-1,Third title
            http://example.test/
        """.trimIndent().toByteArray()

        val result = useCaseServing(playlist)(PLAYLIST_URL)

        assertEquals(ImportStreamPlaylistUseCase.ImportResult.Success(inserted = 0, duplicate = 1, skipped = 1), result)
        assertEquals(listOf("HTTP://EXAMPLE.test:80"), passed.map { it.url })
    }

    @Test
    fun `HLS manifests are identified and never persisted`() = runTest {
        val result = useCaseServing("#EXTM3U\n#EXT-X-TARGETDURATION:10\nhttps://example/segment.ts\n".toByteArray())(PLAYLIST_URL)

        assertEquals(ImportStreamPlaylistUseCase.ImportResult.HlsManifest, result)
        coVerify(exactly = 0) { repository.addAllIgnoringDuplicates(any()) }
    }

    @Test
    fun `a playlist exactly at the contract cap is accepted`() = runTest {
        assertEquals(32 * 1024 * 1024, ImportStreamPlaylistUseCase.MAX_PLAYLIST_BYTES)
        coEvery { repository.addAllIgnoringDuplicates(any()) } answers { firstArg<List<*>>().size }
        val head = "#EXTM3U\nhttp://radio.example/one\n#".toByteArray()
        val body = ByteArray(ImportStreamPlaylistUseCase.MAX_PLAYLIST_BYTES) { 'x'.code.toByte() }
        head.copyInto(body)

        assertEquals(ImportStreamPlaylistUseCase.ImportResult.Success(1), useCaseServing(body)(PLAYLIST_URL))
    }

    @Test
    fun `a JSON body is refused whole and writes nothing`() = runTest {
        val json = "﻿\n  {\n  \"schemaVersion\": 1,\n  \"channels\": [\n    \"http://radio.example/one\"\n  ]\n}\n"

        val result = useCaseServing(json.toByteArray())(PLAYLIST_URL)

        assertEquals(ImportStreamPlaylistUseCase.ImportResult.UnsupportedFormat, result)
        coVerify(exactly = 0) { repository.addAllIgnoringDuplicates(any()) }
    }

    @Test
    fun `a sza-playlist json URL is refused even when the body looks like M3U`() = runTest {
        val playlist = "#EXTM3U\nhttp://radio.example/one\n".toByteArray()

        val result = useCaseServing(playlist)(JSON_PLAYLIST_URL)

        assertEquals(ImportStreamPlaylistUseCase.ImportResult.UnsupportedFormat, result)
        coVerify(exactly = 0) { repository.addAllIgnoringDuplicates(any()) }
    }

    @Test
    fun `an icy station response is refused before its body and writes nothing`() = runTest {
        val playlist = "#EXTM3U\nhttp://radio.example/one\n".toByteArray()

        val result = useCaseServing(playlist, headers = mapOf("icy-name" to "Radio One"))(PLAYLIST_URL)

        assertFailure(result, ImportStreamPlaylistUseCase.FailureReason.MEDIA_STREAM)
    }

    @Test
    fun `an audio media type is refused before its body and writes nothing`() = runTest {
        val result = useCaseServing(ByteArray(MEDIA_BYTES), contentType = "audio/mpeg")(PLAYLIST_URL)

        assertFailure(result, ImportStreamPlaylistUseCase.FailureReason.MEDIA_STREAM)
    }

    @Test
    fun `playlist types of the media families and generic types are still read`() = runTest {
        coEvery { repository.addAllIgnoringDuplicates(any()) } answers { firstArg<List<*>>().size }
        val playlist = "#EXTM3U\n#EXTINF:-1,Radio One\nhttp://radio.example/one\n".toByteArray()

        listOf("application/vnd.apple.mpegurl", "audio/x-scpls", "text/plain", "application/octet-stream")
            .forEach { type ->
                val result = useCaseServing(playlist, type)(PLAYLIST_URL)
                assertEquals(type, ImportStreamPlaylistUseCase.ImportResult.Success(1), result)
            }
    }

    private fun assertFailure(
        result: ImportStreamPlaylistUseCase.ImportResult,
        expected: ImportStreamPlaylistUseCase.FailureReason,
    ) {
        assertEquals(ImportStreamPlaylistUseCase.ImportResult.Failure(expected), result)
        coVerify(exactly = 0) { repository.addAllIgnoringDuplicates(any()) }
    }

    private companion object {
        const val MEDIA_BYTES = 4096
        const val HTTP_OK = 200
        const val PLAYLIST_URL = "http://lists.example/list.m3u"
        const val JSON_PLAYLIST_URL = "http://lists.example/list.sza-playlist.JSON?v=1"
    }
}
