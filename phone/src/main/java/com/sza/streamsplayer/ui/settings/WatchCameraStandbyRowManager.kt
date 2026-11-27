package com.sza.streamsplayer.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.sza.streamsplayer.R
import com.sza.streamsplayer.broadcast.ArmWatchCameraStandbyUseCase
import com.sza.streamsplayer.broadcast.WatchCameraStandby
import com.sza.streamsplayer.domain.repository.SettingsRepository
import com.sza.streamsplayer.ui.common.widget.SettingsToggleRow
import com.sza.streamsplayer.utils.collectOnLifecycle
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * S0135: the "Let my watch see my camera" row of Settings > General - the owner's standing answer to a camera request
 * from the watch in the edition that answers from an arrangement made in advance (`Distribution.offersWatchCameraStandby`),
 * and the camera session that answer stands on. The behaviour is FastMediaSorter's `OperationsWatchCameraStandbyManager`;
 * the class is this product's, written for its own settings page.
 *
 * The row states the live session, not the stored wish: a capture that ended on its own - a reboot, a stop from the
 * watch, a failed camera - must not leave a switch promising a picture nobody is serving. The stored value is the
 * owner's standing answer and is only written here, never read back.
 *
 * The capture is raised here, while the app is on screen, because the platform refuses to create a camera foreground
 * service for an invisible app and grants no exemption a watch message could reach. What the watch's request meets
 * later is a session that already exists.
 */
class WatchCameraStandbyRowManager(
    private val activity: AppCompatActivity,
    private val row: SettingsToggleRow,
    private val standby: ArmWatchCameraStandbyUseCase,
    private val settingsRepository: SettingsRepository,
    private val requestPermissions: (Array<String>) -> Unit,
) {

    /**
     * True from the moment the owner turns the row on until the session is on air or the attempt is given up. The
     * session state reads "not on air" for as long as the camera is starting, and the row must not follow it back to off
     * in that time.
     */
    private var arming = false

    fun bind() {
        row.isVisible = true
        row.setCheckedSilently(standby.isArmed)
        row.setOnCheckedChangeListener { enabled -> onToggled(enabled) }
        activity.collectOnLifecycle(standby.armed) { isArmed ->
            if (arming && !isArmed) return@collectOnLifecycle
            if (row.isChecked != isArmed) row.setCheckedSilently(isArmed)
        }
    }

    /** The answer of the system dialog opened for [STANDBY_PERMISSIONS]; the camera is what the session needs. */
    fun onPermissionResult(cameraGranted: Boolean) {
        if (cameraGranted) arm() else revert(R.string.broadcast_permission_camera_required)
    }

    private fun onToggled(enabled: Boolean) {
        Timber.d("S0135: watch camera standby row chosen")
        arming = enabled
        persist(enabled)
        when {
            !enabled -> standby.disarm()
            isCameraGranted() -> arm()
            else -> requestPermissions(STANDBY_PERMISSIONS)
        }
    }

    private fun arm() {
        arming = true
        activity.lifecycleScope.launch {
            val outcome = try {
                standby.arm()
            } finally {
                arming = false
            }
            if (outcome is WatchCameraStandby.Refused) {
                Timber.w("WatchCameraStandby: arming refused with %s", outcome.refusal)
                revert(R.string.settings_watch_camera_standby_failed)
            }
        }
    }

    /**
     * Puts the switch back and says why.
     *
     * A checked row over a session that was never armed is the one thing this row must never show: the watch would be
     * refused with nothing on the phone explaining it.
     */
    private fun revert(@StringRes message: Int) {
        arming = false
        persist(false)
        row.setCheckedSilently(false)
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
    }

    private fun persist(enabled: Boolean) {
        activity.lifecycleScope.launch {
            settingsRepository.updateSettings { latest ->
                if (latest.broadcast.watchCameraStandby == enabled) {
                    latest
                } else {
                    latest.copy(broadcast = latest.broadcast.copy(watchCameraStandby = enabled))
                }
            }
        }
    }

    private fun isCameraGranted(): Boolean =
        ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    companion object {

        /**
         * The microphone rides along because a session armed without it serves a silent picture, and asking once spares
         * the owner a second dialog when the watch first opens the stream.
         */
        val STANDBY_PERMISSIONS: Array<String> = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
    }
}
