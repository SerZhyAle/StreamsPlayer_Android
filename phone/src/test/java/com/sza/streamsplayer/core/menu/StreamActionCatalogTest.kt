package com.sza.streamsplayer.core.menu

import com.sza.streamsplayer.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * S1424 + STRMOB-0204: channel action menu composition and label resolution (sorter-only actions
 * omitted per STRMOB-0204 A3).
 */
class StreamActionCatalogTest {

    private val catalogChannel = StreamActionCatalog.Facts()

    @Test
    fun `a catalog channel on the streams screen offers pin, shortcut, about, link and removal`() {
        val actions = StreamActionCatalog.actionsFor(MenuActionSurface.MAIN_WINDOW, catalogChannel)

        assertEquals(
            listOf(
                StreamMenuAction.TOGGLE_PIN,
                StreamMenuAction.ADD_SHORTCUT,
                StreamMenuAction.ABOUT_CHANNEL,
                StreamMenuAction.SHARE_LINK,
                StreamMenuAction.REMOVE,
            ),
            actions,
        )
    }

    @Test
    fun `only a user-added channel can be edited`() {
        val manual = StreamActionCatalog.actionsFor(
            MenuActionSurface.MAIN_WINDOW,
            catalogChannel.copy(isManualOrigin = true),
        )

        assertTrue(manual.contains(StreamMenuAction.EDIT))
        assertFalse(
            StreamActionCatalog.actionsFor(MenuActionSurface.MAIN_WINDOW, catalogChannel)
                .contains(StreamMenuAction.EDIT),
        )
    }

    @Test
    fun `reorder rows appear only while the channel sits in a reorderable pinned block`() {
        val reorderable = StreamActionCatalog.actionsFor(
            MenuActionSurface.MAIN_WINDOW,
            catalogChannel.copy(isPinned = true, isReorderable = true),
        )

        assertTrue(reorderable.contains(StreamMenuAction.MOVE_UP))
        assertTrue(reorderable.contains(StreamMenuAction.MOVE_DOWN))
        assertTrue(reorderable.contains(StreamMenuAction.MOVE_TO_TOP))
    }

    @Test
    fun `desktop never offers a reorder row or about channel`() {
        val everythingOn = StreamActionCatalog.Facts(
            isPinned = true,
            isReorderable = true,
            isManualOrigin = true,
        )

        val actions = StreamActionCatalog.actionsFor(MenuActionSurface.LAUNCHER_DESKTOP, everythingOn)

        assertFalse(actions.contains(StreamMenuAction.MOVE_UP))
        assertFalse(actions.contains(StreamMenuAction.MOVE_DOWN))
        assertFalse(actions.contains(StreamMenuAction.MOVE_TO_TOP))
        assertFalse(actions.contains(StreamMenuAction.ABOUT_CHANNEL))
        assertTrue(actions.contains(StreamMenuAction.EDIT))
    }

    @Test
    fun `send to watch needs a manual channel AND the wear gate`() {
        assertTrue(
            StreamActionCatalog.actionsFor(
                MenuActionSurface.MAIN_WINDOW,
                catalogChannel.copy(isManualOrigin = true, wearSendAvailable = true),
            ).contains(StreamMenuAction.SEND_TO_WATCH),
        )
        assertFalse(
            StreamActionCatalog.actionsFor(
                MenuActionSurface.MAIN_WINDOW,
                catalogChannel.copy(wearSendAvailable = true),
            ).contains(StreamMenuAction.SEND_TO_WATCH),
        )
        assertFalse(
            StreamActionCatalog.actionsFor(
                MenuActionSurface.MAIN_WINDOW,
                catalogChannel.copy(isManualOrigin = true),
            ).contains(StreamMenuAction.SEND_TO_WATCH),
        )
    }

    @Test
    fun `S1944 - open on watch needs only the wear gate, unlike its neighbour`() {
        assertTrue(
            StreamActionCatalog.actionsFor(
                MenuActionSurface.MAIN_WINDOW,
                catalogChannel.copy(wearSendAvailable = true),
            ).contains(StreamMenuAction.OPEN_ON_WATCH),
        )
        assertTrue(
            StreamActionCatalog.actionsFor(
                MenuActionSurface.MAIN_WINDOW,
                catalogChannel.copy(isManualOrigin = true, wearSendAvailable = true),
            ).contains(StreamMenuAction.OPEN_ON_WATCH),
        )
        assertFalse(
            StreamActionCatalog.actionsFor(
                MenuActionSurface.MAIN_WINDOW,
                catalogChannel.copy(isManualOrigin = true),
            ).contains(StreamMenuAction.OPEN_ON_WATCH),
        )
    }

    @Test
    fun `the pin caption flips with the channel state`() {
        val pinned = StreamActionCatalog.Facts(isPinned = true)

        assertEquals(R.string.streams_unpin, StreamActionCatalog.labelRes(StreamMenuAction.TOGGLE_PIN, pinned))
        assertEquals(R.string.streams_pin, StreamActionCatalog.labelRes(StreamMenuAction.TOGGLE_PIN, catalogChannel))
    }

    @Test
    fun `a host that cannot run an action leaves it out rather than showing it dead`() {
        val actions = StreamActionCatalog.actionsFor(
            MenuActionSurface.LAUNCHER_DESKTOP,
            catalogChannel,
        ) { it != StreamMenuAction.SHARE_LINK }

        assertFalse(actions.contains(StreamMenuAction.SHARE_LINK))
        assertTrue(actions.contains(StreamMenuAction.REMOVE))
    }
}
