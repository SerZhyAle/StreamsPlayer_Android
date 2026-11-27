package com.sza.streamsplayer.ui.player.helpers

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.sza.streamsplayer.MainActivity
import com.sza.streamsplayer.R
import com.sza.streamsplayer.core.notification.NotificationIcons
import com.sza.streamsplayer.core.notification.NotificationIds
import com.sza.streamsplayer.ui.exchange.ExchangeReceiverRuntime
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import javax.inject.Inject

/**
 * S4609: the one line a broadcast leaves behind when the background audio service cannot go on and no window of this
 * app is in front to say why - a password, a refused certificate, an ended or unreachable broadcast. The tap opens the
 * catalog, where [ExchangeReceiverRuntime] shows the failure it kept.
 */
class BroadcastStoppedNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    // S3155 pattern: a POST_NOTIFICATIONS check first and runCatching for a revocation between it and the post.
    @SuppressLint("MissingPermission")
    fun show(channelTitle: String, ended: Boolean = false) {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) {
            Timber.i("BroadcastStoppedNotifier: notifications not allowed, the stop cannot be shown")
            return
        }
        ensureChannel()
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(ExchangeReceiverRuntime.EXTRA_STOPPED_NOTICE, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val open = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // LIVE-BROADCAST item T: a deliberate end says so in the line itself; any other stop sends the user to the app.
        val text = context.getString(if (ended) R.string.exchange_failure_ended else R.string.broadcast_stopped_text)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(NotificationIcons.STATUS_BAR)
            .setContentTitle(channelTitle)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(NOTIFICATION_ID, notification) }
            .onFailure { Timber.i(it, "BroadcastStoppedNotifier: notification suppressed") }
    }

    // The donor posts on its own media playback channel; here that channel belongs to Media3's provider, so the
    // notice has its own, at the same low importance: the sound has already stopped, the line only says why.
    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.broadcast_stopped_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
    }

    private companion object {
        const val NOTIFICATION_ID = NotificationIds.BROADCAST_STOPPED_IN_BACKGROUND
        const val CHANNEL_ID = "broadcast_stopped"
    }
}
