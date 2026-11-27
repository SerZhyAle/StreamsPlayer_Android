package com.sza.streamsplayer.ui.settings.helpers

import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.sza.streamsplayer.R
import com.sza.streamsplayer.ui.common.widget.SettingsToggleRow
import com.sza.streamsplayer.ui.remotecontrol.ExternalControlActivity
import com.sza.streamsplayer.ui.settings.RemoteControlSettingsResult
import com.sza.streamsplayer.ui.settings.RemoteControlSettingsViewModel
import com.sza.streamsplayer.utils.collectOnLifecycle

/**
 * The External control group of the exchange screen (WINDOW.md section 2): the listening switch and the way to the
 * External control screen, and nothing else of remote control. Turning the switch on here opens the screen at T3.
 */
class RemoteControlSettingsPanelManager(
    private val activity: AppCompatActivity,
    private val row: SettingsToggleRow,
    private val openButton: MaterialButton,
    private val viewModel: RemoteControlSettingsViewModel,
) {
    private var listening = false

    fun bind() {
        row.isEnabled = false
        row.setOnCheckedChangeListener { on ->
            row.setCheckedSilently(listening)
            viewModel.setListening(on)
        }
        openButton.setOnClickListener { open() }
        activity.collectOnLifecycle(viewModel.listening) {
            listening = it
            row.setCheckedSilently(it)
            row.isEnabled = true
        }
        activity.collectOnLifecycle(viewModel.results) { result ->
            when (result) {
                RemoteControlSettingsResult.OpenControllers -> open(openControllers = true)
                RemoteControlSettingsResult.SaveFailed ->
                    Toast.makeText(activity, R.string.external_control_save_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun open(openControllers: Boolean = false) {
        activity.startActivity(ExternalControlActivity.intent(activity, openControllers))
    }
}
