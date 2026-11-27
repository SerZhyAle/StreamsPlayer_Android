package com.sza.streamsplayer.ui.exchange

import android.app.Activity
import android.app.AlertDialog
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.sza.streamsplayer.MainActivity
import com.sza.streamsplayer.R
import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorDto
import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorParser
import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorStore
import com.sza.streamsplayer.data.exchange.BroadcastDescriptorOrigin
import com.sza.streamsplayer.data.exchange.CastReceiverHandler
import com.sza.streamsplayer.data.exchange.DeviceExchangeEnvelope
import com.sza.streamsplayer.data.exchange.EntryStore
import com.sza.streamsplayer.data.exchange.ExchangeCertificateChangedException
import com.sza.streamsplayer.data.exchange.directory.SealedDirectoryOpener
import com.sza.streamsplayer.data.exchange.session.DeviceExchangeControlStream
import com.sza.streamsplayer.data.exchange.session.DeviceExchangeWelcome
import com.sza.streamsplayer.domain.player.BroadcastDirectoryEnds
import com.sza.streamsplayer.domain.player.BroadcastEndedException
import com.sza.streamsplayer.ui.player.FullscreenPlayerActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import timber.log.Timber

/** Application-owned receiver lifetime. Never opens an account stream for a foreign descriptor. */
@Singleton
class ExchangeReceiverRuntime @Inject constructor(
    @ApplicationContext private val context: Context,
    private val entries: EntryStore,
    private val control: DeviceExchangeControlStream,
    private val descriptors: BroadcastDescriptorStore,
    private val sealedOpener: SealedDirectoryOpener? = null,
) : Application.ActivityLifecycleCallbacks, DeviceExchangeControlStream.Listener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = CastReceiverHandler()
    private val parser = BroadcastDescriptorParser()
    private var resumed = WeakReference<Activity>(null)
    private var castPlayer = WeakReference<Activity>(null)
    private var offerJob: Job? = null
    private var pendingId: String? = null
    private var startedCount = 0
    private var initialized = false
    private var activeDialog: AlertDialog? = null
    // S4609: the playback failure no window could show, until the stopped notice opens the app.
    private var unshownFailure: Exception? = null
    private val preferences get() = context.getSharedPreferences("exchange_receiver", Context.MODE_PRIVATE)
    var playImmediately: Boolean
        get() = preferences.getBoolean("play_cast_immediately", false)
        set(value) { preferences.edit().putBoolean("play_cast_immediately", value).apply() }

    fun start(application: Application) {
        if (initialized) return
        initialized = true
        application.registerActivityLifecycleCallbacks(this)
        control.addListener(this)
        handler.onRequestUserConsent = { broadcast, from ->
            ask(R.string.cast_offer_title, context.getString(R.string.cast_offer_message,
                broadcast.title.orEmpty(), from), R.string.cast_offer_accept, R.string.cast_offer_decline)
        }
        handler.onStartPlayback = { broadcast -> startCast(broadcast) }
        handler.openSealed = { id, descriptor, sealed ->
            val opener = sealedOpener
            // Without an opener the entry read is discarded, and the IO hop it costs would
            // hand the rest of the cast flow to another thread; answer synchronously then.
            if (opener == null) descriptor
            else {
                val own = withContext(Dispatchers.IO) { entries.getEntry()?.deviceId }
                if (own == null) descriptor
                else withContext(Dispatchers.IO) { opener.openCast(own, id, descriptor, sealed) }
            }
        }
        handler.onStopPlayback = { id ->
            castPlayer.get()?.takeIf { it.intent.getStringExtra(EXTRA_CAST_ID) == id }?.finish()
            castPlayer.clear()
        }
    }

    suspend fun confirmCertificate(fingerprint: String, hostPort: String): Boolean = withContext(Dispatchers.Main.immediate) {
        ask(R.string.cert_pin_title, "$hostPort\n" + context.getString(R.string.cert_pin_message, fingerprint),
            R.string.cert_pin_accept, R.string.action_cancel, icon = R.drawable.ic_exchange_mark_small)
    }

    suspend fun askBroadcastPassword(refused: Boolean): String? = withContext(Dispatchers.Main.immediate) {
        val activity = resumed.get() as? androidx.appcompat.app.AppCompatActivity ?: return@withContext null
        if (activity.isFinishing || activity.isDestroyed) return@withContext null
        val prompt = com.sza.streamsplayer.ui.streams.helpers.StreamBroadcastPasswordPromptManager(activity)
        try { prompt.ask(refused) } finally { prompt.close() }
    }

    /** True while a window of this app is in front to show a dialog or ask a question in. */
    fun hasWindow(): Boolean = resumed.get()?.let { !it.isFinishing && !it.isDestroyed } == true

    /**
     * Shows [error] in the window in front and answers true. S4609: with no window the failure is kept and the answer is
     * false - the caller leaves the stopped notice, whose tap shows the kept failure here (see [onActivityResumed]).
     */
    fun showPlaybackFailure(error: Exception): Boolean {
        val activity = resumed.get()?.takeUnless { it.isFinishing || it.isDestroyed }
        if (activity == null) {
            unshownFailure = error
            return false
        }
        unshownFailure = null
        if (error is BroadcastEndedException) {
            showBroadcastEnded(activity, error)
            return true
        }
        val builder = AlertDialog.Builder(activity)
        if (com.sza.streamsplayer.domain.player.BroadcastPlaybackPairs.isPasswordRefusal(error)) {
            builder.setTitle(R.string.broadcast_password_title)
                .setMessage(R.string.broadcast_password_wrong)
                .setPositiveButton(android.R.string.ok, null)
        } else if (error is com.sza.streamsplayer.data.exchange.UnsupportedBroadcastAuthException) {
            builder.setMessage(R.string.broadcast_auth_unsupported)
                .setPositiveButton(android.R.string.ok, null)
        } else if (error is ExchangeCertificateChangedException) {
            builder.setIcon(R.drawable.ic_exchange_mark_small)
                .setTitle(R.string.cert_changed_title)
                .setMessage(activity.getString(R.string.cert_changed_message, error.pinned, error.presented))
                .setPositiveButton(android.R.string.ok, null)
        } else if (error is com.sza.streamsplayer.data.exchange.BroadcastNoRouteException) {
            // S0042: which route needed what, not only "not available".
            builder.setTitle(R.string.streams_unavailable_title)
                .setMessage(com.sza.streamsplayer.ui.exchange.helpers.ExchangeMessageText.noRoute(activity, error.refusal))
                .setPositiveButton(android.R.string.ok, null)
        } else {
            builder.setTitle(R.string.streams_unavailable_title)
                .setMessage(R.string.stream_not_available)
                .setPositiveButton(android.R.string.ok, null)
        }
        // A sealed route is no question of reaching a server, so the connection check is not offered for it.
        val sealedRefusal = error is com.sza.streamsplayer.data.exchange.BroadcastNoRouteException &&
            error.refusal == com.sza.streamsplayer.data.exchange.BroadcastRouteRefusal.SEALED_KEYS_MISSING
        if (activity is androidx.fragment.app.FragmentActivity && !sealedRefusal) {
            builder.setNeutralButton(R.string.exchange_diagnose_button) { _, _ ->
                val failure = com.sza.streamsplayer.data.exchange.ExchangeLocalFailureClassifier.of(error)
                ExchangeDiagnosisDialog.show(
                    fragmentManager = activity.supportFragmentManager,
                    message = failure.message,
                    host = null,
                )
            }
        }
        builder.show()
        return true
    }

    /**
     * LIVE-BROADCAST item T: the ended state of a broadcast the background service played - a clear status and an
     * explicit reconnect, which plays the channel again through the catalog's own tap path; no removal, no diagnosis.
     */
    private fun showBroadcastEnded(activity: Activity, ended: BroadcastEndedException) {
        val builder = AlertDialog.Builder(activity)
            .setTitle(R.string.stream_broadcast_ended_title)
            .setMessage(activity.getString(R.string.stream_broadcast_ended_message, ended.channelTitle))
            .setNegativeButton(R.string.action_close, null)
        ended.channelUrl?.let { url ->
            builder.setPositiveButton(R.string.stream_broadcast_reconnect) { _, _ ->
                activity.startActivity(Intent(activity, MainActivity::class.java)
                    .putExtra(EXTRA_RECONNECT_URL, url)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            }
        }
        builder.show()
    }

    /** [icon] 0 draws no picture; the certificate prompt passes the exchange mark (S0039, EXCHANGE-MARK rule 8 (c)). */
    private suspend fun ask(title: Int, message: String, accept: Int, decline: Int, icon: Int = 0): Boolean {
        val activity = resumed.get()?.takeUnless { it.isFinishing || it.isDestroyed } ?: return false
        return suspendCancellableCoroutine { continuation ->
            val dialog = AlertDialog.Builder(activity).setIcon(icon).setTitle(title).setMessage(message)
                .setPositiveButton(accept) { _, _ -> if (continuation.isActive) continuation.resume(true) }
                .setNegativeButton(decline) { _, _ -> if (continuation.isActive) continuation.resume(false) }
                .setOnCancelListener { if (continuation.isActive) continuation.resume(false) }.create()
            activeDialog?.cancel()
            activeDialog = dialog
            dialog.setOnDismissListener {
                if (activeDialog === dialog) activeDialog = null
                if (continuation.isActive) continuation.resume(false)
            }
            continuation.invokeOnCancellation { activity.runOnUiThread { dialog.dismiss() } }
            dialog.show()
        }
    }

    override fun onEnvelope(envelope: DeviceExchangeEnvelope) {
        scope.launch {
            when (envelope.type) {
                DeviceExchangeEnvelope.TYPE_CAST_OFFER -> {
                    offerJob?.cancel()
                    pendingId = envelope.obj("broadcast")?.get("broadcastId")?.takeIf { it.isJsonPrimitive }?.asString
                    handler.playImmediately = playImmediately && resumed.get() != null
                    offerJob = scope.launch {
                        handler.handleCastOffer(envelope, parser, { answer ->
                            scope.launch(Dispatchers.IO) { control.post(answer) }
                        })
                    }
                }
                DeviceExchangeEnvelope.TYPE_CAST_STOP -> stop(envelope.string("broadcastId").orEmpty())
                DeviceExchangeEnvelope.TYPE_BROADCAST_END -> {
                    val id = envelope.string("broadcastId").orEmpty()
                    // LIVE-BROADCAST item U: the removal does not close a player that still delivers; the player of
                    // this broadcast, a cast one included, reads it at its stop and shows the end.
                    BroadcastDirectoryEnds.onRemoved(id)
                    dropPendingOffer(id)
                }
                DeviceExchangeEnvelope.TYPE_CHANGED -> {
                    envelope.obj("upserts")?.getAsJsonArray("broadcasts")?.forEach { record ->
                        val id = record.takeIf { it.isJsonObject }?.asJsonObject?.get("broadcastId")
                        if (id != null && id.isJsonPrimitive) BroadcastDirectoryEnds.onAnnounced(id.asString)
                    }
                    val ids = envelope.obj("removals")?.getAsJsonArray("broadcastIds")
                    ids?.forEach {
                        if (it.isJsonPrimitive) {
                            BroadcastDirectoryEnds.onRemoved(it.asString)
                            dropPendingOffer(it.asString)
                        }
                    }
                }
            }
        }
    }

    override fun onSessionOpened(welcome: DeviceExchangeWelcome) {
        scope.launch(Dispatchers.IO) { control.post(DeviceExchangeEnvelope.of(DeviceExchangeEnvelope.TYPE_SUBSCRIBE)) }
    }

    override fun onSessionClosed() {
        scope.launch { offerJob?.cancel(); pendingId = null }
    }

    private fun stop(id: String) {
        dropPendingOffer(id)
        handler.handleBroadcastEnded(id)
    }

    private fun dropPendingOffer(id: String) {
        if (id == pendingId) { offerJob?.cancel(); pendingId = null }
    }

    private fun startCast(broadcast: BroadcastDescriptorDto) {
        val activity = resumed.get()?.takeUnless { it.isFinishing || it.isDestroyed } ?: return
        val id = handler.currentBroadcastId ?: return
        descriptors.saveDescriptor(broadcast.url, broadcast.sourceId, broadcast, BroadcastDescriptorOrigin.CAST)
        activity.startActivity(Intent(activity, FullscreenPlayerActivity::class.java).apply {
            putExtra(FullscreenPlayerActivity.EXTRA_CHANNEL_URL, broadcast.url)
            putExtra(FullscreenPlayerActivity.EXTRA_CHANNEL_TITLE, broadcast.title.orEmpty())
            putExtra(EXTRA_CAST_ID, id)
        })
    }

    suspend fun playbackActive(active: Boolean) = withContext(Dispatchers.IO) {
        control.setEntry(entries.getEntry())
        control.updatePlaybackActive(active)
    }
    fun playbackStopped() { scope.launch(Dispatchers.IO) { control.updatePlaybackActive(false) } }
    fun refreshAccount() { scope.launch(Dispatchers.IO) { control.setEntry(connectedEntry()) } }

    private suspend fun connectedEntry() = entries.getAccountEntry()
        ?.takeIf { it.state == com.sza.streamsplayer.data.exchange.ExchangeAccountState.Connected }
        ?.toDeviceExchangeAccountEntry()

    override fun onActivityStarted(activity: Activity) {
        startedCount++
        scope.launch(Dispatchers.IO) {
            control.setEntry(connectedEntry())
            control.updateActivityForeground(startedCount > 0)
        }
    }
    override fun onActivityResumed(activity: Activity) {
        resumed = WeakReference(activity)
        activity.intent.getStringExtra(EXTRA_CAST_ID)?.let { id ->
            if (id != handler.currentBroadcastId) activity.finish() else castPlayer = WeakReference(activity)
        }
        // Read once: the extra is dropped so a later resume of the same window does not ask again.
        if (activity.intent.getBooleanExtra(EXTRA_STOPPED_NOTICE, false)) {
            activity.intent.removeExtra(EXTRA_STOPPED_NOTICE)
            Timber.d("STRMOB-0182: stopped notice opened the app")
            unshownFailure?.let { showPlaybackFailure(it) }
        }
        refreshAccount()
    }
    override fun onActivityPaused(activity: Activity) {
        if (resumed.get() === activity) {
            activeDialog?.cancel()
            resumed.clear()
        }
    }
    override fun onActivityStopped(activity: Activity) {
        startedCount = (startedCount - 1).coerceAtLeast(0)
        scope.launch(Dispatchers.IO) { control.updateActivityForeground(startedCount > 0) }
    }
    override fun onActivityDestroyed(activity: Activity) {
        if (castPlayer.get() === activity) castPlayer.clear()
    }
    override fun onActivityCreated(activity: Activity, state: Bundle?) {}
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {}

    companion object {
        const val EXTRA_CAST_ID = "exchange_cast_id"

        /** S4609: set on the intent of the stopped notice, so the window it opens shows the kept failure. */
        const val EXTRA_STOPPED_NOTICE = "broadcast_stopped_notice"
        // LIVE-BROADCAST item T: the stored address of a channel whose ended dialog asked to reconnect.
        const val EXTRA_RECONNECT_URL = "broadcast_reconnect_url"
    }
}
