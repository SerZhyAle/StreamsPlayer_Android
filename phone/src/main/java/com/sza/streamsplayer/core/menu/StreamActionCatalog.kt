package com.sza.streamsplayer.core.menu

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.sza.streamsplayer.R

/**
 * One row of a channel's action menu, ported from FMS_A S1424.
 * Sorter-only entries (Favorites, Add desktop window, Open in VR) are omitted per STRMOB-0204 A3.
 */
enum class StreamMenuAction(@param:DrawableRes val iconRes: Int) {
    TOGGLE_PIN(R.drawable.ic_pin),
    MOVE_UP(R.drawable.ic_arrow_upward),
    MOVE_DOWN(R.drawable.ic_arrow_downward),
    MOVE_TO_TOP(R.drawable.ic_move_to_top),
    ADD_SHORTCUT(R.drawable.ic_widget_resource_launch),
    EDIT(R.drawable.ic_edit),
    SEND_TO_WATCH(R.drawable.ic_watch),
    OPEN_ON_WATCH(R.drawable.ic_watch),
    ABOUT_CHANNEL(R.drawable.ic_info),
    SHARE_LINK(R.drawable.ic_share),
    REMOVE(R.drawable.ic_delete),
    ;

    val menuItemId: Int get() = ordinal + FIRST_MENU_ITEM_ID

    companion object {
        private const val FIRST_MENU_ITEM_ID = 1

        fun byMenuItemId(itemId: Int): StreamMenuAction? = entries.getOrNull(itemId - FIRST_MENU_ITEM_ID)
    }
}

/**
 * Single source of a channel overflow menu's composition (ported from FMS_A S1424).
 */
object StreamActionCatalog {

    data class Facts(
        val isPinned: Boolean = false,
        val isReorderable: Boolean = false,
        val isManualOrigin: Boolean = false,
        val wearSendAvailable: Boolean = false,
        val isVideoKind: Boolean = false,
    )

    private val DESKTOP_EXCLUDED = setOf(
        StreamMenuAction.MOVE_UP,
        StreamMenuAction.MOVE_DOWN,
        StreamMenuAction.MOVE_TO_TOP,
        StreamMenuAction.ABOUT_CHANNEL,
    )

    fun actionsFor(
        surface: MenuActionSurface,
        facts: Facts,
        canRun: (StreamMenuAction) -> Boolean = { true },
    ): List<StreamMenuAction> = StreamMenuAction.entries.filter { action ->
        isRelevant(action, facts) && isOfferedOn(surface, action) && canRun(action)
    }

    @StringRes
    fun labelRes(action: StreamMenuAction, facts: Facts): Int = when (action) {
        StreamMenuAction.TOGGLE_PIN -> if (facts.isPinned) R.string.streams_unpin else R.string.streams_pin
        StreamMenuAction.MOVE_UP -> R.string.streams_move_up
        StreamMenuAction.MOVE_DOWN -> R.string.streams_move_down
        StreamMenuAction.MOVE_TO_TOP -> R.string.streams_move_to_top
        StreamMenuAction.ADD_SHORTCUT -> R.string.streams_add_to_home_screen
        StreamMenuAction.EDIT -> R.string.streams_edit
        StreamMenuAction.SEND_TO_WATCH -> R.string.stream_action_send_to_watch
        StreamMenuAction.OPEN_ON_WATCH -> R.string.stream_action_open_on_watch
        StreamMenuAction.ABOUT_CHANNEL -> R.string.stream_info_menu_title
        StreamMenuAction.SHARE_LINK -> R.string.streams_send_link
        StreamMenuAction.REMOVE -> R.string.streams_remove
    }

    private fun isOfferedOn(surface: MenuActionSurface, action: StreamMenuAction): Boolean =
        surface != MenuActionSurface.LAUNCHER_DESKTOP || action !in DESKTOP_EXCLUDED

    private fun isRelevant(action: StreamMenuAction, facts: Facts): Boolean = when (action) {
        StreamMenuAction.MOVE_UP, StreamMenuAction.MOVE_DOWN, StreamMenuAction.MOVE_TO_TOP ->
            facts.isReorderable
        StreamMenuAction.EDIT -> facts.isManualOrigin
        StreamMenuAction.SEND_TO_WATCH -> facts.isManualOrigin && facts.wearSendAvailable
        StreamMenuAction.OPEN_ON_WATCH -> facts.wearSendAvailable
        else -> true
    }
}
