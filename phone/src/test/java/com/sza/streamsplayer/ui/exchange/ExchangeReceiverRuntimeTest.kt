package com.sza.streamsplayer.ui.exchange

import com.sza.streamsplayer.data.exchange.security.FakeKeyCipher
import android.app.Activity
import android.app.AlertDialog
import android.app.Application
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.os.Looper
import android.view.View
import com.google.gson.JsonParser
import com.sza.streamsplayer.MainActivity
import com.sza.streamsplayer.R
import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorDto
import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorSerializer
import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorStore
import com.sza.streamsplayer.data.exchange.DeviceExchangeEnvelope
import com.sza.streamsplayer.data.exchange.InMemoryEntryStore
import com.sza.streamsplayer.data.exchange.session.DeviceExchangeControlStream
import com.sza.streamsplayer.domain.player.BroadcastEndedException
import com.sza.streamsplayer.ui.player.FullscreenPlayerActivity
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import java.io.IOException
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ExchangeReceiverRuntimeTest {
    private val control = mockk<DeviceExchangeControlStream>(relaxed = true)
    private lateinit var runtime: ExchangeReceiverRuntime
    private lateinit var descriptors: BroadcastDescriptorStore

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val app = RuntimeEnvironment.getApplication() as Application
        app.getSharedPreferences("exchange_receiver", Context.MODE_PRIVATE).edit().clear().commit()
        descriptors = BroadcastDescriptorStore(app, FakeKeyCipher())
        runtime = ExchangeReceiverRuntime(app, InMemoryEntryStore(), control, descriptors)
        runtime.start(app)
    }
    @After fun tearDown() { Dispatchers.resetMain() }

    private fun offer(id: String = "test-broadcast") = DeviceExchangeEnvelope.of(DeviceExchangeEnvelope.TYPE_CAST_OFFER) {
        addProperty("fromDeviceId", "sender")
        add("broadcast", com.google.gson.JsonObject().apply {
            addProperty("broadcastId", id)
            add("descriptor", JsonParser.parseString(BroadcastDescriptorSerializer().serialize(
                BroadcastDescriptorDto(url = "http://localhost/live.aac", mode = "AUDIO_ONLY", title = "Live"))))
        })
    }

    @Test fun `cast asks by default and acceptance persists descriptor before launching player`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        assertFalse(runtime.playImmediately)
        runtime.onEnvelope(offer())
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull(dialog)
        assertNull(shadowOf(activity).nextStartedActivity)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val intent = shadowOf(activity).nextStartedActivity
        assertEquals(FullscreenPlayerActivity::class.java.name, intent.component?.className)
        assertEquals("test-broadcast", intent.getStringExtra(ExchangeReceiverRuntime.EXTRA_CAST_ID))
        assertNotNull(descriptors.getByUrl("http://localhost/live.aac"))
    }

    @Test fun `cast stop while consent is pending dismisses dialog and never launches playback`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        runtime.onEnvelope(offer())
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        runtime.onEnvelope(DeviceExchangeEnvelope.of(DeviceExchangeEnvelope.TYPE_CAST_STOP) {
            addProperty("broadcastId", "test-broadcast")
        })
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(dialog.isShowing)
        assertNull(shadowOf(activity).nextStartedActivity)
        coVerify(exactly = 0) { control.post(match { it.type == "cast-answer" && it.boolean("accepted") == true }) }
    }

    // LIVE-BROADCAST item U (STRMOB-0043): a directory removal never closes a player that may still deliver - the player
    // reads it at its stop and shows the end - while the sender's cast stop still closes its own player.
    @Test fun `immediate cast setting persists, a removal leaves the player and a cast stop finishes only its player`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        runtime.playImmediately = true
        runtime.onEnvelope(offer())
        val intent = shadowOf(activity).nextStartedActivity
        assertNotNull(intent)
        val player = Robolectric.buildActivity(Activity::class.java, intent).setup().get()
        runtime.onEnvelope(DeviceExchangeEnvelope.of(DeviceExchangeEnvelope.TYPE_CHANGED) {
            add("removals", com.google.gson.JsonObject().apply {
                add("broadcastIds", com.google.gson.JsonArray().apply { add("test-broadcast") })
            })
        })
        assertFalse(player.isFinishing)
        runtime.onEnvelope(DeviceExchangeEnvelope.of(DeviceExchangeEnvelope.TYPE_CAST_STOP) {
            addProperty("broadcastId", "test-broadcast")
        })
        assertTrue(player.isFinishing)
        assertFalse(activity.isFinishing)
        assertTrue(runtime.playImmediately)
    }

    private fun stoppedNoticeIntent() = Intent(RuntimeEnvironment.getApplication(), Activity::class.java)
        .putExtra(ExchangeReceiverRuntime.EXTRA_STOPPED_NOTICE, true)

    @Test fun `a failure no window can show is kept and shown when the stopped notice opens the app`() {
        assertFalse(runtime.hasWindow())
        assertFalse(runtime.showPlaybackFailure(IOException("link lost")))
        assertNull(ShadowAlertDialog.getLatestAlertDialog())
        val opened = Robolectric.buildActivity(Activity::class.java, stoppedNoticeIntent()).setup().get()
        assertTrue(runtime.hasWindow())
        assertNotNull(ShadowAlertDialog.getLatestAlertDialog())
        assertFalse(opened.intent.hasExtra(ExchangeReceiverRuntime.EXTRA_STOPPED_NOTICE))
    }

    @Test fun `a window shows the failure at once and keeps nothing for a later notice`() {
        Robolectric.buildActivity(Activity::class.java).setup()
        assertTrue(runtime.showPlaybackFailure(IOException("link lost")))
        val shown = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull(shown)
        Robolectric.buildActivity(Activity::class.java, stoppedNoticeIntent()).setup()
        assertSame(shown, ShadowAlertDialog.getLatestAlertDialog())
    }

    @Test fun `a kept failure waits for the notice and an ordinary resume does not show it`() {
        assertFalse(runtime.showPlaybackFailure(IOException("link lost")))
        Robolectric.buildActivity(Activity::class.java).setup()
        assertNull(ShadowAlertDialog.getLatestAlertDialog())
    }

    // LIVE-BROADCAST item T (STRMOB-0043): the ended state of a broadcast the background service played - its own
    // words, a Reconnect that plays the channel again through the catalog, and no connection check.
    @Test fun `an ended broadcast shows the ended dialog whose Reconnect replays the channel from the catalog`() {
        val window = Robolectric.buildActivity(Activity::class.java).setup().get()
        assertTrue(runtime.showPlaybackFailure(BroadcastEndedException(ENDED_URL, "Night radio")))
        val shown = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull(shown)
        assertEquals(View.GONE, shown.getButton(DialogInterface.BUTTON_NEUTRAL).visibility)
        val reconnect = shown.getButton(DialogInterface.BUTTON_POSITIVE)
        assertEquals(window.getString(R.string.stream_broadcast_reconnect), reconnect.text.toString())
        reconnect.performClick()
        val started = shadowOf(window).nextStartedActivity
        assertEquals(MainActivity::class.java.name, started.component?.className)
        assertEquals(ENDED_URL, started.getStringExtra(ExchangeReceiverRuntime.EXTRA_RECONNECT_URL))
    }

    private companion object {
        const val ENDED_URL = "http://192.168.1.5:8080/live"
    }
}
