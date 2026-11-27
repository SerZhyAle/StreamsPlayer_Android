package com.sza.streamsplayer.ui.streams.helpers

import android.content.Context
import android.graphics.Bitmap
import androidx.annotation.VisibleForTesting
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.sza.streamsplayer.R
import com.sza.streamsplayer.core.icon.DecoratedShortcutIcons
import com.sza.streamsplayer.data.local.db.StreamSourceEntity
import com.sza.streamsplayer.widget.StreamPlayLaunchActivity

/**
 * S0637: builds and requests a pinned home-screen shortcut for one stream source. Kept out of the
 * Activity (Rule 3); instantiate with the Activity context at the call site - no Hilt binding needed.
 *
 * S1471: the tap intent now starts background playback through [StreamPlayLaunchActivity] without
 * opening the Streams screen, and that trampoline falls back to the Streams screen whenever background
 * playback does not apply (non-audio channel, setting off, no network, unknown URL).
 */
class StreamShortcutPinManager(private val context: Context) {

    /**
     * Requests the launcher to pin a shortcut for [source]. Returns false when the launcher does not
     * support pinning (API < 26 or an unsupported launcher), so the caller can show a message.
     *
     * S1067: [iconBitmap] is the channel's favicon tile from the sprite-atlas when available; it is
     * used as the shortcut icon so the pin matches the channel's list/grid thumbnail instead of the
     * generic media-kind vector. Null (channel has no atlas favicon) falls back to that vector.
     * createWithBitmap (legacy) not createWithAdaptiveBitmap - adaptive masks the outer 25% and would
     * crop the square favicon.
     */
    fun requestPin(source: StreamSourceEntity, iconBitmap: Bitmap? = null): Boolean {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return false
        return ShortcutManagerCompat.requestPinShortcut(context, buildShortcut(source, iconBitmap), null)
    }

    /** The shortcut [requestPin] hands to the launcher; split out so its shape is checked without a launcher. */
    @VisibleForTesting
    internal fun buildShortcut(source: StreamSourceEntity, iconBitmap: Bitmap?): ShortcutInfoCompat {
        val icon = iconBitmap?.let { IconCompat.createWithBitmap(it) }
            ?: DecoratedShortcutIcons.forGlyph(context, iconFor(source.mediaKind), R.color.color_icon_plate_teal)
        return ShortcutInfoCompat.Builder(context, "$SHORTCUT_ID_PREFIX${source.id}")
            .setShortLabel(source.title)
            .setLongLabel(source.title)
            .setIcon(icon)
            .setIntent(StreamPlayLaunchActivity.createIntent(context, source.url))
            .build()
    }

    // Mirrors StreamSourceAdapter's default row icon so the shortcut icon matches the channel's row icon.
    private fun iconFor(mediaKind: String): Int =
        if (mediaKind.equals("AUDIO", ignoreCase = true)) R.drawable.ic_radio else R.drawable.ic_video

    companion object {

        /**
         * S1471: shared with MigrateStreamShortcutsUseCase, which recognises this ticket's stale pins by
         * this prefix. Duplicating the literal there would let the two id schemes drift apart silently.
         */
        const val SHORTCUT_ID_PREFIX = "stream_"
    }
}
