package com.sza.streamsplayer.wear.ui.common

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** S0153: clock stays visible only while item 0 clears the clock and battery bar bottom edge. */
class WearClockClearanceTest {

    @Test
    fun `empty or unlaid-out list keeps clock visible`() {
        assertTrue(isClockClearOfFirstItem(totalItemsCount = 0, hasVisibleItems = false, firstItemTopPx = null, clockBottomPx = 50f))
        assertTrue(isClockClearOfFirstItem(totalItemsCount = 5, hasVisibleItems = false, firstItemTopPx = null, clockBottomPx = 50f))
    }

    @Test
    fun `missing first item hides clock once items are laid out`() {
        assertFalse(isClockClearOfFirstItem(totalItemsCount = 5, hasVisibleItems = true, firstItemTopPx = null, clockBottomPx = 50f))
    }

    @Test
    fun `first item at or below clock clearance keeps clock visible and hides when scrolled above it`() {
        assertTrue(isClockClearOfFirstItem(totalItemsCount = 5, hasVisibleItems = true, firstItemTopPx = 56f, clockBottomPx = 50f))
        assertTrue(isClockClearOfFirstItem(totalItemsCount = 5, hasVisibleItems = true, firstItemTopPx = 50f, clockBottomPx = 50f))
        assertFalse(isClockClearOfFirstItem(totalItemsCount = 5, hasVisibleItems = true, firstItemTopPx = 49.9f, clockBottomPx = 50f))
    }
}
