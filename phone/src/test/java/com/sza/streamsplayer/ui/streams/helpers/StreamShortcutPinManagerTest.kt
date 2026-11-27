package com.sza.streamsplayer.ui.streams.helpers

import android.content.Context
import android.graphics.Bitmap
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.graphics.drawable.IconCompat
import com.sza.streamsplayer.data.local.db.StreamSourceEntity
import com.sza.streamsplayer.widget.StreamPlayLaunchActivity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * S0127: the shape of the shortcut the pin entry hands to the launcher - the id scheme STREAM-BANK 07
 * section 9 names, the headless trampoline as the tap target (S1471) and the icon rule of STREAM-BANK 04
 * section 8 (the favicon tile as a plain bitmap, the decorated glyph when the channel has no tile).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StreamShortcutPinManagerTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    private val manager get() = StreamShortcutPinManager(context)

    @Test
    fun `the shortcut id is the stream prefix and the channel id`() {
        val info = manager.buildShortcut(channel(), iconBitmap = null)

        assertEquals("stream_", StreamShortcutPinManager.SHORTCUT_ID_PREFIX)
        assertEquals("stream_row-1", info.id)
    }

    @Test
    fun `both labels are the channel title`() {
        val info = manager.buildShortcut(channel(title = "Jazz FM"), iconBitmap = null)

        assertEquals("Jazz FM", info.shortLabel.toString())
        assertEquals("Jazz FM", info.longLabel.toString())
    }

    @Test
    fun `a tap runs the headless trampoline with the channel address`() {
        val info = manager.buildShortcut(channel(url = "https://radio.example/live.mp3"), iconBitmap = null)

        assertEquals(StreamPlayLaunchActivity::class.java.name, info.intent.component?.className)
        assertEquals(StreamPlayLaunchActivity.ACTION_PLAY_STREAM_HEADLESS, info.intent.action)
        assertEquals(
            "https://radio.example/live.mp3",
            info.intent.getStringExtra(StreamPlayLaunchActivity.EXTRA_STREAM_URL),
        )
    }

    @Test
    fun `a favicon tile becomes a plain bitmap icon, not an adaptive one`() {
        val tile = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)

        val info = manager.buildShortcut(channel(), iconBitmap = tile)

        assertEquals(IconCompat.TYPE_BITMAP, iconOf(info).type)
    }

    @Test
    fun `a channel with no tile gets the decorated glyph, audio and video alike`() {
        listOf("AUDIO", "VIDEO").forEach { kind ->
            val info = manager.buildShortcut(channel(mediaKind = kind), iconBitmap = null)

            assertEquals(kind, IconCompat.TYPE_ADAPTIVE_BITMAP, iconOf(info).type)
        }
    }

    // getIcon is restricted to the library group; the test reads it only to see which icon kind was chosen.
    @Suppress("RestrictedApi")
    private fun iconOf(info: ShortcutInfoCompat): IconCompat = checkNotNull(info.icon)

    private fun channel(
        title: String = "Channel",
        url: String = "https://example.com/live.m3u8",
        mediaKind: String = "AUDIO",
    ) = StreamSourceEntity(
        id = "row-1",
        url = url,
        title = title,
        mediaKind = mediaKind,
        sourceOrigin = "MANUAL",
        sortIndex = 0,
        addedAt = 0L,
    )
}
