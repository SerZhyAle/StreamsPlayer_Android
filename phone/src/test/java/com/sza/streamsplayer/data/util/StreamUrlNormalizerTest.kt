package com.sza.streamsplayer.data.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * S1511 - Phase 01 Step 01.1.
 *
 * One test per normalization rule, plus the two cases the step names explicitly: scheme case must fold
 * together, path case must not. Pure JVM - the normalizer holds no Android type.
 */
class StreamUrlNormalizerTest {

    @Test
    fun `addresses differing only in scheme case normalize equal`() {
        assertEquals(
            StreamUrlNormalizer.normalize("http://example.com/live.m3u8"),
            StreamUrlNormalizer.normalize("HTTP://example.com/live.m3u8"),
        )
    }

    @Test
    fun `addresses differing only in host case normalize equal`() {
        assertEquals(
            StreamUrlNormalizer.normalize("http://example.com/live.m3u8"),
            StreamUrlNormalizer.normalize("http://Example.COM/live.m3u8"),
        )
    }

    @Test
    fun `addresses differing only in path case do not normalize equal`() {
        assertNotEquals(
            StreamUrlNormalizer.normalize("http://example.com/Live.m3u8"),
            StreamUrlNormalizer.normalize("http://example.com/live.m3u8"),
        )
    }

    @Test
    fun `default port is dropped`() {
        assertEquals("http://example.com/live", StreamUrlNormalizer.normalize("http://example.com:80/live"))
        assertEquals("https://example.com/live", StreamUrlNormalizer.normalize("https://example.com:443/live"))
    }

    @Test
    fun `non-default port is kept`() {
        assertEquals("http://example.com:8080/live", StreamUrlNormalizer.normalize("http://example.com:8080/live"))
    }

    @Test
    fun `trailing slash is dropped`() {
        assertEquals("http://example.com/live", StreamUrlNormalizer.normalize("http://example.com/live/"))
        assertEquals("http://example.com", StreamUrlNormalizer.normalize("http://example.com/"))
    }

    @Test
    fun `query is preserved verbatim`() {
        val url = "http://example.com/live?Token=AbC&x=1"
        assertEquals(url, StreamUrlNormalizer.normalize(url))
    }

    @Test
    fun `surrounding whitespace is trimmed`() {
        assertEquals("http://example.com/live", StreamUrlNormalizer.normalize("  http://example.com/live  "))
    }

    @Test
    fun `unparsable address falls back to the trimmed original`() {
        assertEquals("not an address", StreamUrlNormalizer.normalize(" not an address/ "))
    }

    @Test
    fun `playlistKey folds scheme, host case, default port, and http origin slash`() {
        assertEquals(
            StreamUrlNormalizer.playlistKey("HTTP://EXAMPLE.test:80"),
            StreamUrlNormalizer.playlistKey("http://example.test/"),
        )
        assertEquals(
            StreamUrlNormalizer.playlistKey("HTTPS://EXAMPLE.test:443"),
            StreamUrlNormalizer.playlistKey("https://example.test/"),
        )
        assertEquals("http://example.test/", StreamUrlNormalizer.playlistKey("HTTP://EXAMPLE.test:80"))
    }

    @Test
    fun `playlistKey keeps http and https distinct`() {
        assertNotEquals(
            StreamUrlNormalizer.playlistKey("https://example.test/"),
            StreamUrlNormalizer.playlistKey("http://example.test/"),
        )
    }

    @Test
    fun `playlistKey preserves non-root trailing slash and path case`() {
        assertNotEquals(
            StreamUrlNormalizer.playlistKey("http://example.test/live"),
            StreamUrlNormalizer.playlistKey("http://example.test/live/"),
        )
        assertNotEquals(
            StreamUrlNormalizer.playlistKey("http://example.test/Live"),
            StreamUrlNormalizer.playlistKey("http://example.test/live"),
        )
        assertEquals("http://example.test/live/", StreamUrlNormalizer.playlistKey("HTTP://EXAMPLE.test:80/live/"))
    }

    @Test
    fun `playlistKey preserves query order, query case, fragment, userinfo, and percent escapes`() {
        assertNotEquals(
            StreamUrlNormalizer.playlistKey("http://example.test/live?a=1&b=2"),
            StreamUrlNormalizer.playlistKey("http://example.test/live?b=2&a=1"),
        )
        assertNotEquals(
            StreamUrlNormalizer.playlistKey("http://example.test/live?Token=AbC"),
            StreamUrlNormalizer.playlistKey("http://example.test/live?token=abc"),
        )
        assertNotEquals(
            StreamUrlNormalizer.playlistKey("http://example.test/live#One"),
            StreamUrlNormalizer.playlistKey("http://example.test/live#one"),
        )
        assertNotEquals(
            StreamUrlNormalizer.playlistKey("http://example.test/live#"),
            StreamUrlNormalizer.playlistKey("http://example.test/live"),
        )
        assertNotEquals(
            StreamUrlNormalizer.playlistKey("http://User:Pass@example.test/live"),
            StreamUrlNormalizer.playlistKey("http://user:Pass@example.test/live"),
        )
        assertNotEquals(
            StreamUrlNormalizer.playlistKey("http://example.test/a%2Fb"),
            StreamUrlNormalizer.playlistKey("http://example.test/a%2fb"),
        )
        assertEquals(
            StreamUrlNormalizer.playlistKey("http://example.test?"),
            StreamUrlNormalizer.playlistKey("http://example.test/?"),
        )
    }

    @Test
    fun `playlistKey for rtsp folds default port 554 and preserves origin and non-root slashes`() {
        assertNotEquals(
            StreamUrlNormalizer.playlistKey("rtsp://example.test/"),
            StreamUrlNormalizer.playlistKey("rtsp://example.test"),
        )
        assertEquals(
            StreamUrlNormalizer.playlistKey("rtsp://EXAMPLE.test:554/live/"),
            StreamUrlNormalizer.playlistKey("rtsp://example.test/live/"),
        )
        assertEquals("rtsp://example.test/live/", StreamUrlNormalizer.playlistKey("rtsp://EXAMPLE.test:554/live/"))
    }

    @Test
    fun `playlistKey preserves non-default port and unparsed trimmed spelling`() {
        assertEquals("http://example.test:8080/live/", StreamUrlNormalizer.playlistKey("http://EXAMPLE.test:8080/live/"))
        assertEquals("not an address/", StreamUrlNormalizer.playlistKey(" not an address/ "))
    }
}
