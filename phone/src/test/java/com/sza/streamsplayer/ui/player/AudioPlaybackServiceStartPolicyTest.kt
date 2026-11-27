package com.sza.streamsplayer.ui.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies the idle-restart and active-media predicates of [AudioPlaybackService] without requiring
 * a Hilt service harness.
 */
class AudioPlaybackServiceStartPolicyTest {

    @Test
    fun `empty player reports no active media`() {
        assertFalse(AudioPlaybackService.hasActiveMediaState(mediaItemCount = 0))
        assertTrue(AudioPlaybackService.hasActiveMediaState(mediaItemCount = 1))
    }

    @Test
    fun `null intent with empty player triggers idle stop`() {
        assertTrue(
            AudioPlaybackService.shouldStopIdleStartCommand(
                hasIntent = false,
                hasActiveMedia = false,
            ),
        )
    }

    @Test
    fun `explicit intent or active media does not trigger idle stop`() {
        assertFalse(
            AudioPlaybackService.shouldStopIdleStartCommand(
                hasIntent = false,
                hasActiveMedia = true,
            ),
        )
        assertFalse(
            AudioPlaybackService.shouldStopIdleStartCommand(
                hasIntent = true,
                hasActiveMedia = false,
            ),
        )
        assertFalse(
            AudioPlaybackService.shouldStopIdleStartCommand(
                hasIntent = true,
                hasActiveMedia = true,
            ),
        )
    }
}
