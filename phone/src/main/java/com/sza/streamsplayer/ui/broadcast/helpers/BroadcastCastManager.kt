package com.sza.streamsplayer.ui.broadcast.helpers

import android.view.View
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.sza.streamsplayer.R
import com.sza.streamsplayer.broadcast.BroadcastSourceController
import com.sza.streamsplayer.broadcast.BroadcastState
import com.sza.streamsplayer.data.exchange.publish.BroadcastExchangePublisher
import com.sza.streamsplayer.data.exchange.publish.CastEligibility
import com.sza.streamsplayer.data.exchange.publish.CastRequestSender
import com.sza.streamsplayer.domain.model.ExchangeMessage
import com.sza.streamsplayer.ui.common.support.ExchangePortalLinks
import com.sza.streamsplayer.ui.exchange.helpers.ExchangeMessageText
import com.sza.streamsplayer.util.showBoundTo
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/**
 * S4116 phase 07, strategic 6.4: the broadcast panel's "Cast to my devices" - a multi-select list of the receivers
 * that can play this broadcast, with presence in words, one `cast` per chosen receiver, and every `cast-result`
 * explained (item R). Shown while a live broadcast is published on the account's exchange server.
 *
 * Carried in this tree's shape (S0095): the donor reads receivers and results through `ExchangeCastCoordinator`;
 * here the protocol half is `exchange-core` - [BroadcastExchangePublisher.castTargets], `castTo` and `onCastResult`.
 */
class BroadcastCastManager @Inject constructor(
    private val publisher: BroadcastExchangePublisher,
    private val controller: BroadcastSourceController,
) {

    private var available = false
    private var live = false
    private var listing = false
    private var names: Map<String, String> = emptyMap()

    fun setup(activity: AppCompatActivity, button: MaterialButton) {
        button.setOnClickListener { openPicker(activity, button) }
        // The publisher is a singleton that outlives this activity: the callback is dropped again in [onDetach].
        publisher.onCastResult = { result -> activity.runOnUiThread { showResult(activity, result) } }
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    publisher.state.collect {
                        available = it is BroadcastExchangePublisher.PublishState.Published
                        render(button)
                    }
                }
                launch {
                    controller.state.collect {
                        live = it is BroadcastState.Live
                        render(button)
                    }
                }
            }
        }
    }

    /** The screen goes away: the singleton publisher must not keep the activity through the result callback. */
    fun onDetach() {
        publisher.onCastResult = null
    }

    private fun render(button: MaterialButton) {
        button.visibility = if (available && live) View.VISIBLE else View.GONE
        button.isEnabled = !listing
    }

    private fun openPicker(activity: AppCompatActivity, button: MaterialButton) {
        if (listing) return
        listing = true
        render(button)
        activity.lifecycleScope.launch {
            val targets = try {
                publisher.castTargets()
            } finally {
                listing = false
                render(button)
            }
            Timber.d("S0095: cast picker receivers=%s", targets?.size)
            when {
                targets == null -> toast(activity, R.string.exchange_cast_list_failed)
                targets.isEmpty() -> toast(activity, R.string.exchange_cast_no_receivers)
                else -> showChoice(activity, targets)
            }
        }
    }

    private fun showChoice(activity: AppCompatActivity, targets: List<CastEligibility.Target>) {
        names = targets.associate { it.deviceId to it.name }
        val labels = targets.map { target ->
            val presence = activity.getString(
                if (target.online) R.string.exchange_devices_device_online else R.string.exchange_devices_device_offline
            )
            activity.getString(R.string.exchange_devices_device_details, target.name, presence)
        }.toTypedArray()
        val checked = BooleanArray(targets.size)
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.exchange_cast_pick_title)
            .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton(R.string.exchange_cast_send) { _, _ ->
                val chosen = targets.filterIndexed { index, _ -> checked[index] }.map { it.deviceId }
                if (chosen.isEmpty()) {
                    toast(activity, R.string.exchange_cast_nothing_chosen)
                } else {
                    onSent(activity, send(chosen), chosen.size)
                }
            }
            .setNeutralButton(R.string.exchange_portal_link_broadcast) { _, _ ->
                ExchangePortalLinks.open(activity, ExchangePortalLinks.Page.BROADCAST_RECEIVE)
            }
            .setNegativeButton(R.string.cancel, null)
            .showBoundTo(activity)
    }

    /** One `cast` per receiver; the publisher sends none unless the broadcast is published, and that is told as a failure. */
    private fun send(receivers: List<String>): Int {
        if (publisher.state.value !is BroadcastExchangePublisher.PublishState.Published) return 0
        receivers.forEach(publisher::castTo)
        return receivers.size
    }

    private fun onSent(activity: AppCompatActivity, sent: Int, chosen: Int) {
        if (sent < chosen) {
            toast(activity, R.string.exchange_cast_send_failed)
        } else {
            Toast.makeText(activity, activity.getString(R.string.exchange_cast_sent, sent), Toast.LENGTH_SHORT).show()
        }
    }

    private fun showResult(activity: AppCompatActivity, result: CastRequestSender.CastResult) {
        val name = names[result.receiverDeviceId] ?: activity.getString(R.string.exchange_cast_unknown_device)
        val text = if (result.accepted) {
            activity.getString(R.string.exchange_cast_result_accepted, name)
        } else {
            activity.getString(
                R.string.exchange_failure_named,
                name,
                activity.getString(ExchangeMessageText.what(ExchangeMessage.ofCast(result.reason))),
            )
        }
        Toast.makeText(activity, text, Toast.LENGTH_LONG).show()
    }

    private fun toast(activity: AppCompatActivity, @StringRes text: Int) {
        Toast.makeText(activity, text, Toast.LENGTH_LONG).show()
    }
}
