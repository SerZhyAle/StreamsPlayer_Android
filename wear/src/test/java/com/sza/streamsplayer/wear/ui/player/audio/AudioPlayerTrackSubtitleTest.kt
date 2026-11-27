package com.sza.streamsplayer.wear.ui.player.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** S0153: suppresses duplicate track title when it repeats the station name. */
class AudioPlayerTrackSubtitleTest {

    @Test
    fun `suppresses null blank and duplicate titles`() {
        assertNull(audioPlayerTrackSubtitle("# 100 GREATEST HEAVY METAL", null))
        assertNull(audioPlayerTrackSubtitle("# 100 GREATEST HEAVY METAL", "   "))
        assertNull(audioPlayerTrackSubtitle("# 100 GREATEST HEAVY METAL", "# 100 GREATEST HEAVY METAL"))
        assertNull(audioPlayerTrackSubtitle("Jazz FM", " jazz fm "))
    }

    @Test
    fun `keeps distinct track title`() {
        assertEquals("Miles Davis - So What", audioPlayerTrackSubtitle("Jazz FM", "Miles Davis - So What"))
    }
}
