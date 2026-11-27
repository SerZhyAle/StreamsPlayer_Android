package com.sza.streamsplayer.ui.streams.helpers

import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.C
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.sza.streamsplayer.R
import com.sza.streamsplayer.data.local.db.StreamSourceEntity
import com.sza.streamsplayer.ui.player.helpers.AudioServiceController
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Ported coverage for donor S4749 (user-paused state callback) and S4750 (finite track completion
 * clears the mini control and active channel state).
 */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class StreamInlineAudioManagerTest {

    class HostActivity : AppCompatActivity() {
        override fun onCreate(savedInstanceState: android.os.Bundle?) {
            setTheme(R.style.Theme_StreamsPlayer)
            super.onCreate(savedInstanceState)
        }
    }

    private fun channel(id: String = "radio") = StreamSourceEntity(
        id = id,
        url = "https://host/$id",
        title = "Station $id",
        mediaKind = "AUDIO",
        sourceOrigin = "MANUAL",
        sortIndex = 0,
        addedAt = 0,
    )

    @Test
    fun `toggling pause, resuming, and stopping emit onPausedChanged transitions`() {
        val controller = Robolectric.buildActivity(HostActivity::class.java).setup()
        val host = controller.get()
        val serviceController = mockk<AudioServiceController>(relaxed = true)
        val player = mockk<Player>(relaxed = true)
        var playWhenReady = true
        every { player.playWhenReady } answers { playWhenReady }
        every { player.playWhenReady = any() } answers { playWhenReady = firstArg() }
        every { player.mediaMetadata } returns MediaMetadata.EMPTY
        every { player.isPlaying } answers { playWhenReady }
        val onReady = slot<(Player) -> Unit>()
        every { serviceController.playAudioWithMetadata(any(), any(), any(), any(), any(), capture(onReady)) } answers {
            onReady.captured(player)
        }

        val pausedHistory = mutableListOf<Boolean>()
        val bar = FrameLayout(host)
        val manager = StreamInlineAudioManager(
            host,
            StreamInlineAudioViews(bar, TextView(host), ImageButton(host)),
            serviceController,
            StreamInlineAudioCallbacks(onPausedChanged = { pausedHistory += it }),
        )

        manager.play(channel(), useBackgroundService = true)
        assertTrue(pausedHistory.isEmpty())

        manager.togglePlayPause()
        assertEquals(listOf(true), pausedHistory)
        assertEquals("radio", manager.playingId)

        playWhenReady = true
        manager.togglePlayPause()
        assertEquals(listOf(true, false), pausedHistory)

        manager.togglePlayPause()
        assertEquals(listOf(true, false, true), pausedHistory)

        manager.stop()
        assertEquals(listOf(true, false, true, false), pausedHistory)
        assertNull(manager.playingId)
        assertEquals(View.GONE, bar.visibility)

        manager.release()
        controller.pause().stop().destroy()
    }

    @Test
    fun `attaching to a paused service player notifies onPausedChanged true`() {
        val controller = Robolectric.buildActivity(HostActivity::class.java).setup()
        val host = controller.get()
        val serviceController = mockk<AudioServiceController>(relaxed = true)
        val player = mockk<Player>(relaxed = true)
        every { player.mediaMetadata } returns MediaMetadata.EMPTY
        every { player.playWhenReady } returns false
        every { player.isPlaying } returns false

        val pausedHistory = mutableListOf<Boolean>()
        val manager = StreamInlineAudioManager(
            host,
            StreamInlineAudioViews(FrameLayout(host), TextView(host), ImageButton(host)),
            serviceController,
            StreamInlineAudioCallbacks(onPausedChanged = { pausedHistory += it }),
        )

        manager.attach(channel(), player)
        assertEquals(listOf(true), pausedHistory)

        manager.release()
        controller.pause().stop().destroy()
    }

    @Test
    fun `finite track ending after playback clears mini control and active row`() {
        val controller = Robolectric.buildActivity(HostActivity::class.java).setup()
        val host = controller.get()
        val serviceController = mockk<AudioServiceController>(relaxed = true)
        val player = mockk<Player>(relaxed = true)
        val listener = slot<Player.Listener>()
        every { player.addListener(capture(listener)) } returns Unit
        every { player.mediaMetadata } returns MediaMetadata.EMPTY
        every { player.playWhenReady } returns true
        every { player.isCurrentMediaItemLive } returns false
        every { player.duration } returns 120_000L

        val bar = FrameLayout(host)
        var activeId: String? = null
        var fullStops = 0
        val manager = StreamInlineAudioManager(
            host,
            StreamInlineAudioViews(bar, TextView(host), ImageButton(host)),
            serviceController,
            StreamInlineAudioCallbacks(
                onPlayingChanged = { activeId = it },
                onManualFullStop = { fullStops++ },
            ),
        )

        manager.attach(channel(), player)
        listener.captured.onPlaybackStateChanged(Player.STATE_READY)
        assertEquals(View.VISIBLE, bar.visibility)
        assertEquals("radio", activeId)

        listener.captured.onPlaybackStateChanged(Player.STATE_ENDED)
        assertEquals(View.GONE, bar.visibility)
        assertNull(manager.playingId)
        assertNull(activeId)
        assertEquals(1, fullStops)

        manager.release()
        controller.pause().stop().destroy()
    }

    @Test
    fun `finite track ending before playback never clears mini control prematurely`() {
        val controller = Robolectric.buildActivity(HostActivity::class.java).setup()
        val host = controller.get()
        val serviceController = mockk<AudioServiceController>(relaxed = true)
        val player = mockk<Player>(relaxed = true)
        val listener = slot<Player.Listener>()
        every { player.addListener(capture(listener)) } returns Unit
        every { player.mediaMetadata } returns MediaMetadata.EMPTY
        every { player.playWhenReady } returns true
        every { player.isCurrentMediaItemLive } returns false
        every { player.duration } returns 120_000L

        val bar = FrameLayout(host)
        val manager = StreamInlineAudioManager(
            host,
            StreamInlineAudioViews(bar, TextView(host), ImageButton(host)),
            serviceController,
        )

        manager.attach(channel(), player)
        listener.captured.onPlaybackStateChanged(Player.STATE_ENDED)
        assertEquals(View.VISIBLE, bar.visibility)
        assertEquals("radio", manager.playingId)

        manager.release()
        controller.pause().stop().destroy()
    }

    @Test
    fun `live stream ending after playback stays on reconnect path rather than hiding bar`() {
        val controller = Robolectric.buildActivity(HostActivity::class.java).setup()
        val host = controller.get()
        val serviceController = mockk<AudioServiceController>(relaxed = true)
        val player = mockk<Player>(relaxed = true)
        val listener = slot<Player.Listener>()
        every { player.addListener(capture(listener)) } returns Unit
        every { player.mediaMetadata } returns MediaMetadata.EMPTY
        every { player.playWhenReady } returns true
        every { player.isCurrentMediaItemLive } returns true
        every { player.duration } returns C.TIME_UNSET

        val bar = FrameLayout(host)
        val manager = StreamInlineAudioManager(
            host,
            StreamInlineAudioViews(bar, TextView(host), ImageButton(host)),
            serviceController,
        )

        manager.attach(channel(), player)
        listener.captured.onPlaybackStateChanged(Player.STATE_READY)
        listener.captured.onPlaybackStateChanged(Player.STATE_ENDED)
        assertEquals(View.VISIBLE, bar.visibility)
        assertEquals("radio", manager.playingId)

        manager.release()
        controller.pause().stop().destroy()
    }
}
