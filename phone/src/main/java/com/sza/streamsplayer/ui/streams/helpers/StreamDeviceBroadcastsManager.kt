package com.sza.streamsplayer.ui.streams.helpers

import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.view.isVisible
import com.sza.streamsplayer.R
import com.sza.streamsplayer.databinding.ItemDeviceBroadcastRowBinding
import com.sza.streamsplayer.ui.streams.own.LiveBroadcast
import com.sza.streamsplayer.ui.streams.own.LiveKind

/**
 * State rendered by [StreamDeviceBroadcastsManager] for the collapsible "Device broadcasts" section.
 */
data class DeviceBroadcastsSectionState(
    val available: Boolean = false,
    val expanded: Boolean = false,
    val loading: Boolean = false,
    val stale: Boolean = false,
    val items: List<LiveBroadcast> = emptyList(),
)

/**
 * Renders the collapsible "Broadcasts of my devices" section of the streams catalog (ported from
 * FMS_A S4116/S4626 and backed by SP's single-account [LiveBroadcast] directory projection).
 */
class StreamDeviceBroadcastsManager(
    private val section: View,
    private val status: TextView,
    private val list: LinearLayout,
    private val portalLink: View,
    private val onChosen: (LiveBroadcast) -> Unit,
    onPortalLink: () -> Unit,
) {

    private var renderedItems: List<LiveBroadcast> = emptyList()

    init {
        portalLink.setOnClickListener { onPortalLink() }
    }

    fun setAvailable(available: Boolean) {
        section.isVisible = available
    }

    fun render(state: DeviceBroadcastsSectionState) {
        section.isVisible = state.available
        val items = if (state.expanded) state.items else emptyList()
        val statusText: Int? = when {
            !state.expanded -> null
            items.isEmpty() && state.loading -> R.string.streams_device_broadcasts_loading
            items.isEmpty() -> R.string.streams_device_broadcasts_empty
            state.stale -> R.string.exchange_directory_some_unreachable
            else -> null
        }
        status.isVisible = statusText != null
        statusText?.let(status::setText)
        portalLink.isVisible = state.expanded
        list.isVisible = items.isNotEmpty()
        if (items != renderedItems) {
            list.removeAllViews()
            items.forEach { list.addView(row(it)) }
            renderedItems = items
        }
    }

    private fun row(item: LiveBroadcast): View {
        val context = list.context
        val row = ItemDeviceBroadcastRowBinding.inflate(LayoutInflater.from(context), list, false)
        row.tvBroadcastTitle.text = item.title?.takeIf { it.isNotBlank() }
            ?: context.getString(R.string.streams_device_broadcast_untitled)
        val parts = listOfNotNull(
            item.deviceName?.takeIf { it.isNotBlank() },
            context.getString(modeLabel(item.kind)),
            if (!item.playable) context.getString(R.string.streams_device_broadcast_unsupported) else null,
        )
        row.tvBroadcastDetails.text = parts.joinToString(DETAILS_SEPARATOR)
        row.root.setOnClickListener { onChosen(item) }
        return row.root
    }

    @StringRes
    private fun modeLabel(kind: LiveKind?): Int = when (kind) {
        LiveKind.AUDIO -> R.string.broadcast_entry_mode_audio_only
        LiveKind.VIDEO -> R.string.broadcast_entry_mode_video_audio
        null -> R.string.streams_device_broadcast_unsupported
    }

    private companion object {
        const val DETAILS_SEPARATOR = " - "
    }
}
