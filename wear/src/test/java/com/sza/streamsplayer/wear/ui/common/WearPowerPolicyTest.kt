package com.sza.streamsplayer.wear.ui.common

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * S2536: the watch module carries no Compose UI instrumentation at all, so anything not asserted as
 * pure logic here can only be checked by hand on a real watch.
 *
 * S0103: the donor covers two halves, the policy matrix the draw sites read and the verdict that feeds it. The verdict
 * is `resolveWearPowerPolicyLevel` in the sorter-only `data/power` package the port cut, so only the matrix half is
 * carried; the six verdict cases stay with the donor.
 */
class WearPowerPolicyTest {

    @After
    fun reset() {
        WearPowerPolicy.update(PowerPolicyLevel.NORMAL)
    }

    @Test
    fun `cold start allows everything`() {
        assertEquals(PowerPolicyLevel.NORMAL, WearPowerPolicy.level)
        assertTrue(WearPowerPolicy.mayAnimate(AnimationIntent.DECORATIVE))
        assertTrue(WearPowerPolicy.mayAnimate(AnimationIntent.AMBIENT))
        assertTrue(WearPowerPolicy.mayAnimate(AnimationIntent.FUNCTIONAL))
    }

    @Test
    fun `reduced stops ornament and keeps the rest`() {
        WearPowerPolicy.update(PowerPolicyLevel.REDUCED)

        assertFalse(WearPowerPolicy.mayAnimate(AnimationIntent.DECORATIVE))
        assertTrue(WearPowerPolicy.mayAnimate(AnimationIntent.AMBIENT))
        assertTrue(WearPowerPolicy.mayAnimate(AnimationIntent.FUNCTIONAL))
    }

    @Test
    fun `saving leaves only bounded state feedback`() {
        WearPowerPolicy.update(PowerPolicyLevel.SAVING)

        assertFalse(WearPowerPolicy.mayAnimate(AnimationIntent.DECORATIVE))
        assertFalse(WearPowerPolicy.mayAnimate(AnimationIntent.AMBIENT))
        assertTrue(WearPowerPolicy.mayAnimate(AnimationIntent.FUNCTIONAL))
    }
}
