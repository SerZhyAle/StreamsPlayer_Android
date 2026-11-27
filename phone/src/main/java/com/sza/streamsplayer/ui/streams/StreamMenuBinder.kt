package com.sza.streamsplayer.ui.streams

import android.view.Menu
import com.sza.streamsplayer.core.menu.MenuActionSurface
import com.sza.streamsplayer.core.menu.StreamActionCatalog
import com.sza.streamsplayer.core.menu.StreamMenuAction
import com.sza.streamsplayer.data.local.db.StreamSourceEntity

/**
 * Fills a channel's overflow menu from [StreamActionCatalog], for the streams-screen list row
 * and grid tile alike (ported from FMS_A S1424).
 */
object StreamMenuBinder {

    private const val ORIGIN_MANUAL = "MANUAL"
    const val ORIGIN_LIVE_BROADCAST = "LIVE_BROADCAST"

    private val LIVE_EXCLUDED_ACTIONS = setOf(
        StreamMenuAction.TOGGLE_PIN,
        StreamMenuAction.MOVE_UP,
        StreamMenuAction.MOVE_DOWN,
        StreamMenuAction.MOVE_TO_TOP,
        StreamMenuAction.ADD_SHORTCUT,
        StreamMenuAction.EDIT,
        StreamMenuAction.SEND_TO_WATCH,
        StreamMenuAction.REMOVE,
    )

    private val VIDEO_KINDS = setOf("VIDEO", "RTSP")

    fun factsOf(
        source: StreamSourceEntity,
        pinnedRows: List<StreamSourceEntity>,
        wearSendAvailable: Boolean,
    ) = StreamActionCatalog.Facts(
        isPinned = source.pinned,
        isReorderable = source.pinned && pinnedRows.size > 1,
        isManualOrigin = source.sourceOrigin == ORIGIN_MANUAL,
        wearSendAvailable = wearSendAvailable,
        isVideoKind = source.mediaKind in VIDEO_KINDS,
    )

    fun build(
        menu: Menu,
        source: StreamSourceEntity,
        pinnedRows: List<StreamSourceEntity>,
        facts: StreamActionCatalog.Facts,
        canRun: (StreamMenuAction) -> Boolean,
    ) {
        val isLive = source.sourceOrigin == ORIGIN_LIVE_BROADCAST
        val pinnedIndex = pinnedRows.indexOfFirst { it.id == source.id }
        StreamActionCatalog.actionsFor(MenuActionSurface.MAIN_WINDOW, facts) { action ->
            if (isLive && action in LIVE_EXCLUDED_ACTIONS) false else canRun(action)
        }.forEach { action ->
            menu.add(Menu.NONE, action.menuItemId, Menu.NONE, StreamActionCatalog.labelRes(action, facts))
                .isEnabled = isEnabled(action, pinnedIndex, pinnedRows.lastIndex)
        }
    }

    private fun isEnabled(action: StreamMenuAction, pinnedIndex: Int, lastPinnedIndex: Int): Boolean =
        when (action) {
            StreamMenuAction.MOVE_UP, StreamMenuAction.MOVE_TO_TOP -> pinnedIndex > 0
            StreamMenuAction.MOVE_DOWN -> pinnedIndex < lastPinnedIndex
            else -> true
        }
}
