package com.sza.streamsplayer.ui.player.helpers

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import com.sza.streamsplayer.MainActivity
import com.sza.streamsplayer.R
import com.sza.streamsplayer.core.notification.NotificationIds
import com.sza.streamsplayer.ui.exchange.ExchangeReceiverRuntime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** S4609: the stopped notice names the channel, says what happened and opens the catalog with the kept failure. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BroadcastStoppedNotifierTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val manager: NotificationManager get() = app.getSystemService(NotificationManager::class.java)

    @Test fun `the notice names the channel and its tap opens the catalog with the kept failure`() {
        BroadcastStoppedNotifier(app).show("Night radio")

        val posted = shadowOf(manager).getNotification(NotificationIds.BROADCAST_STOPPED_IN_BACKGROUND)
        assertNotNull(posted)
        assertEquals("Night radio", posted.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals(
            app.getString(R.string.broadcast_stopped_text),
            posted.extras.getCharSequence(Notification.EXTRA_TEXT).toString(),
        )
        assertTrue(posted.flags and Notification.FLAG_AUTO_CANCEL != 0)
        val opened = shadowOf(posted.contentIntent).savedIntent
        assertEquals(MainActivity::class.java.name, opened.component?.className)
        assertTrue(opened.getBooleanExtra(ExchangeReceiverRuntime.EXTRA_STOPPED_NOTICE, false))
        assertNotNull(manager.getNotificationChannel(posted.channelId))
    }

    // LIVE-BROADCAST item T: a deliberate end says so in the line itself (the DEVICE-EXCHANGE item DY text).
    @Test fun `the notice of an ended broadcast says it has ended`() {
        BroadcastStoppedNotifier(app).show("Night radio", ended = true)

        val posted = shadowOf(manager).getNotification(NotificationIds.BROADCAST_STOPPED_IN_BACKGROUND)
        assertEquals(
            app.getString(R.string.exchange_failure_ended),
            posted.extras.getCharSequence(Notification.EXTRA_TEXT).toString(),
        )
    }

    @Test fun `nothing is posted while the user has notifications off`() {
        shadowOf(manager).setNotificationsEnabled(false)

        BroadcastStoppedNotifier(app).show("Night radio")

        assertNull(shadowOf(manager).getNotification(NotificationIds.BROADCAST_STOPPED_IN_BACKGROUND))
    }
}
