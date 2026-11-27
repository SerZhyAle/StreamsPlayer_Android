package com.sza.streamsplayer.ui.player.helpers

import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.sza.streamsplayer.R
import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorDto
import com.sza.streamsplayer.domain.player.AfterEndAnswer
import com.sza.streamsplayer.domain.player.BroadcastDirectoryEnds
import com.sza.streamsplayer.domain.player.BroadcastEndDecision
import com.sza.streamsplayer.domain.player.BroadcastEndPolicy
import com.sza.streamsplayer.domain.player.BroadcastReconnectBudget
import com.sza.streamsplayer.domain.player.BroadcastRemovalHold
import com.sza.streamsplayer.domain.player.BroadcastStopSignal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * LIVE-BROADCAST item T with item U in the video screen: once a broadcast played here, its stop becomes the ended state
 * with an explicit reconnect, one reconnect that plays on, or the bounded lost-connection reconnect of section 5.2
 * item 3. Every reconnect resolves the descriptor from the top of its endpoint list (DEVICE-EXCHANGE 7.7).
 *
 * Carried from FastMediaSorter's PlayerBroadcastEndManager (S4444) onto this screen's descriptor resolution: the
 * donor's row resolver, stop use case and directory listing are replaced by [Host.reconnectBroadcast], the after-end
 * check the caller passes and [BroadcastDirectoryEnds]. The ended dialog offers no removal: an ended channel is
 * expected back (S0038).
 */
class PlayerBroadcastEndManager(
    private val activity: AppCompatActivity,
    private val afterEnd: (BroadcastDescriptorDto) -> AfterEndAnswer,
    private val host: Host,
) : DefaultLifecycleObserver {

    interface Host {
        /** Resolves the broadcast from the top of its endpoint list and plays it; [onNoRoute] when nothing plays. */
        fun reconnectBroadcast(onNoRoute: () -> Unit)

        /** Stops any reconnect in flight and keeps the last frame. */
        fun holdPlayback()

        /** The lost-connection question, once the bounded reconnect is spent. */
        fun showLostConnection()

        fun channelTitle(): String

        fun isInPictureInPicture(): Boolean
    }

    private val budget = BroadcastReconnectBudget()
    private val hold = BroadcastRemovalHold()
    private var watchedId: String? = null
    private var removalWatch: Job? = null
    private var pending: Job? = null
    private var dialog: AlertDialog? = null

    /** True once the broadcast played on this screen: from then on a stop is judged here, not walked past. */
    var hasPlayed = false
        private set

    init {
        activity.lifecycle.addObserver(this)
    }

    override fun onDestroy(owner: LifecycleOwner) {
        owner.lifecycle.removeObserver(this)
        dialog?.dismiss()
        dialog = null
    }

    /** Another channel starts: nothing of the previous broadcast is kept. */
    fun reset() {
        hasPlayed = false
        budget.reset()
        hold.reset()
        watchedId = null
        removalWatch?.cancel()
        pending?.cancel()
        dialog?.dismiss()
        dialog = null
    }

    /** The viewer asked to try again after the lost-connection question: a full budget again. */
    fun onUserRetry() = budget.reset()

    /**
     * [descriptor] reached READY: the budget refills and the directory is watched. A removal seen while the stream
     * delivers is only held (item U).
     */
    fun onReady(descriptor: BroadcastDescriptorDto) {
        hasPlayed = true
        budget.reset()
        dialog?.dismiss()
        dialog = null
        val id = BroadcastDirectoryEnds.broadcastIdOf(descriptor)
        if (id != watchedId) {
            watchedId = id
            hold.reset()
            removalWatch?.cancel()
            removalWatch = id?.let { watched ->
                activity.lifecycleScope.launch {
                    BroadcastDirectoryEnds.removals(watched).collect { removed ->
                        if (hold.onDirectory(removed)) onStopped(descriptor, BroadcastStopSignal.DirectoryRemoved)
                    }
                }
            }
        }
        hold.onDelivering()
    }

    /** The played broadcast stopped with [stopSignal]; a held removal makes it the end it is. */
    fun onStopped(descriptor: BroadcastDescriptorDto, stopSignal: BroadcastStopSignal) {
        val signal = hold.atStop(stopSignal)
        Timber.i("PlayerBroadcastEndManager: broadcast stopped - %s (reported %s)", signal, stopSignal)
        Timber.d("STRMOB-0043: video stop judged, signal=%s", signal)
        pending?.cancel()
        pending = activity.lifecycleScope.launch {
            val answer = if (BroadcastEndPolicy.needsCheck(signal)) {
                withContext(Dispatchers.IO) { afterEnd(descriptor) }
            } else {
                null
            }
            when (BroadcastEndPolicy.decide(signal, answer)) {
                BroadcastEndDecision.Ended -> showEnded()
                // The one reconnect answered: play on from the top of the list, still within the budget, so a source
                // that answers and ends at once cannot loop.
                null -> if (budget.tryConsume()) host.reconnectBroadcast(onNoRoute = ::retryOrAsk) else lostConnection()
                else -> retryOrAsk()
            }
        }
    }

    private fun retryOrAsk() {
        if (!budget.tryConsume()) {
            lostConnection()
            return
        }
        val wait = budget.delayMs()
        pending = activity.lifecycleScope.launch {
            delay(wait)
            host.reconnectBroadcast(onNoRoute = ::retryOrAsk)
        }
    }

    private fun lostConnection() {
        Timber.i("PlayerBroadcastEndManager: reconnect budget spent")
        host.holdPlayback()
        if (!host.isInPictureInPicture()) host.showLostConnection()
    }

    private fun showEnded() {
        // The ended broadcast stays ended: a later removal must not raise the dialog again. A reconnect that plays
        // re-arms the watch on its READY.
        removalWatch?.cancel()
        watchedId = null
        host.holdPlayback()
        // A picture-in-picture window has no room for a dialog; the paused frame stays, as for a stream failure.
        if (host.isInPictureInPicture() || activity.isFinishing || activity.isDestroyed) return
        dialog?.dismiss()
        dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.stream_broadcast_ended_title)
            .setMessage(activity.getString(R.string.stream_broadcast_ended_message, host.channelTitle()))
            .setPositiveButton(R.string.stream_broadcast_reconnect) { _, _ -> reconnectOnRequest() }
            .setNegativeButton(R.string.action_close) { _, _ -> activity.finish() }
            .setOnCancelListener { activity.finish() }
            .show()
    }

    private fun reconnectOnRequest() {
        dialog = null
        budget.reset()
        host.reconnectBroadcast(onNoRoute = ::showEnded)
    }
}
