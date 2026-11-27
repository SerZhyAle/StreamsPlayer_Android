package com.sza.streamsplayer.ui.streams.helpers

import android.text.format.DateUtils
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.sza.streamsplayer.R
import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorDto
import com.sza.streamsplayer.domain.model.BroadcastStartState
import com.sza.streamsplayer.util.showBoundTo
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * S4247: the "has not started yet" state of a row imported from a link handed out before its broadcast began
 * (LIVE-BROADCAST item S). The relay is asked for the start only while this dialog's screen is visible; at the start
 * the person presses Play - playing stays the person's action (CI). This tree has no "play at once" setting.
 *
 * The one look at the relay that FastMediaSorter's playback resolver takes before the dialog is the first state here:
 * a broadcast already on air at the tap plays as the tap asked, without the dialog.
 */
class StreamBroadcastWaitManager(
    private val activity: AppCompatActivity,
    private val watchStart: (url: String) -> Flow<BroadcastStartState>,
) {

    private var dialog: AlertDialog? = null
    private var watching: Job? = null

    /** Plays at once unless [descriptor] names a broadcast that has not started yet; then waits on screen first. */
    fun playWhenStarted(descriptor: BroadcastDescriptorDto?, onPlay: () -> Unit) {
        if (descriptor?.isPending == true) show(descriptor.url, onPlay) else onPlay()
    }

    fun show(url: String, onPlay: () -> Unit) {
        dismiss()
        var atTap = true
        // The dialog opens on the first state, so it never shows a message without the link's expiry. Kept outside
        // the STARTED block: a start seen on a return to the screen offers Play, it never plays by itself.
        watching = activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                watchStart(url).collect { state ->
                    render(state, playAtOnce = atTap, onPlay)
                    atTap = false
                }
            }
        }
    }

    fun dismiss() {
        dialog?.dismiss()
        forget()
    }

    private fun render(state: BroadcastStartState, playAtOnce: Boolean, onPlay: () -> Unit) {
        when (state) {
            is BroadcastStartState.Waiting -> showing(waitMessage(state.untilMs), onPlay)
            BroadcastStartState.Started -> if (playAtOnce) {
                dismiss()
                onPlay()
            } else {
                // The watch has ended with the start: a return to the screen must not ask the relay again.
                stopWatching()
                showing(activity.getString(R.string.stream_broadcast_wait_started), onPlay)
                    ?.getButton(AlertDialog.BUTTON_POSITIVE)
                    ?.apply {
                        isVisible = true
                        requestFocus()
                    }
            }
            BroadcastStartState.Expired -> {
                dismiss()
                Toast.makeText(activity, R.string.stream_broadcast_link_expired, Toast.LENGTH_LONG).show()
            }
        }
    }

    /** The open dialog with [message], built on first use; null when the screen can no longer show one. */
    private fun showing(message: String, onPlay: () -> Unit): AlertDialog? {
        dialog?.let { open ->
            open.setMessage(message)
            return open
        }
        val shown = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.stream_broadcast_wait_title)
            .setMessage(message)
            .setPositiveButton(R.string.stream_broadcast_wait_play) { _, _ -> onPlay() }
            .setNegativeButton(R.string.action_close, null)
            // The dismiss message is posted, so a replaced dialog's listener must not stop its successor's watch.
            .setOnDismissListener { closed -> if (dialog === closed) forget() }
            .showBoundTo(activity)
        shown?.getButton(AlertDialog.BUTTON_POSITIVE)?.isVisible = false
        shown?.getButton(AlertDialog.BUTTON_NEGATIVE)?.requestFocus()
        dialog = shown
        return shown
    }

    private fun waitMessage(untilMs: Long): String = activity.getString(
        R.string.stream_broadcast_wait_message,
        DateUtils.formatDateTime(activity, untilMs, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME),
    )

    private fun stopWatching() {
        watching?.cancel()
        watching = null
    }

    private fun forget() {
        stopWatching()
        dialog = null
    }
}
