package com.sza.streamsplayer.player.streaming

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RtspTcpMediaSourceTest {

    @Test
    fun anRtspAddressIsRecognisedWhateverTheCaseOfItsScheme() {
        assertTrue(isRtspAddress("rtsp://192.168.1.20:8554/live"))
        assertTrue(isRtspAddress("RTSP://camera.example/stream1"))
        assertTrue(isRtspAddress("Rtsp://admin:12345@10.0.0.7/ch0"))
    }

    @Test
    fun otherSchemesAndPlainTextAreNotRtsp() {
        assertFalse(isRtspAddress("https://example.com/radio.mp3"))
        assertFalse(isRtspAddress("http://example.com/live.m3u8"))
        assertFalse(isRtspAddress("rtsps://example.com/live"))
        assertFalse(isRtspAddress(""))
    }
}
