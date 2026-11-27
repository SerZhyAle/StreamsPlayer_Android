package com.sza.streamsplayer.core.playback.resilience

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * STREAM-BANK 2.7, document 06 section 2.4 (S0087, S0125): the two audio ladders answer the failure
 * a cleanly closed live stream is fed as, with their own first backoff step and no new constant.
 *
 * Lives beside the ported `StreamEndedRuleTest` rather than in it, so the ported file stays the
 * donor's byte for byte (the standing law, CLAUDE.md section 2).
 */
class StreamEndedLadderTest {

    @Test
    fun `the service ladder answers an ended stream with its first backoff step`() {
        val policy = StreamServiceRetryPolicy()
        policy.onStreamChanged(nowMs = 0L)
        policy.onStreamReady()
        policy.onCatalogStreamPlaying()

        assertEquals(
            StreamServiceRetryDecision.RetryAfter(StreamServiceRetryPolicy.BASE_RETRY_DELAY_MS),
            policy.onFailure(StreamEndedRule.CONNECTION_LOST, nowMs = 60_000L),
        )
    }

    @Test
    fun `the in-app ladder answers an ended stream with its first backoff step`() {
        val policy = StreamInlineRetryPolicy()
        policy.onStreamStarted(nowMs = 0L)

        assertEquals(
            StreamInlineRetryDecision.RetryAfter(StreamInlineRetryPolicy.BASE_RETRY_DELAY_MS),
            policy.onFailure(StreamEndedRule.CONNECTION_LOST, hasEverPlayed = true, usingService = false, nowMs = 60_000L),
        )
    }
}
