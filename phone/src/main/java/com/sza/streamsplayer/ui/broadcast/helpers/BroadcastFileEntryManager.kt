package com.sza.streamsplayer.ui.broadcast.helpers

import android.view.View
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.sza.streamsplayer.broadcast.BroadcastSourceController
import com.sza.streamsplayer.broadcast.BroadcastState
import com.sza.streamsplayer.databinding.ActivityBroadcastControlBinding
import timber.log.Timber

/**
 * S4234: the idle-state entry that broadcasts a stored file. The system document picker hands the
 * picked uri to the controller; the button is shown only where capture exists at all and only while
 * no session is on the air - a file session renders through the same live layout as a captured one,
 * and while one runs the entry has nothing to offer.
 *
 * Owned by [BroadcastControlManager] like the screen's other launchers: registered on the
 * activity's own ActivityResultRegistry and dropped in onDetach, so the singleton never retains
 * a destroyed activity.
 *
 * The prepared-link start guard (S4247) is not part of this product's control screen,
 * so a tap opens the picker or the consent directly.
 */
class BroadcastFileEntryManager {

    private var filePickerLauncher: ActivityResultLauncher<Array<String>>? = null

    fun setup(
        controller: BroadcastSourceController,
        activity: AppCompatActivity,
        binding: ActivityBroadcastControlBinding,
    ) {
        filePickerLauncher = activity.registerForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri != null) {
                Timber.d("BroadcastFileEntryManager: file picked, handing it to the controller")
                controller.startFile(uri)
            }
        }
        binding.btnBroadcastFile.setOnClickListener {
            filePickerLauncher?.launch(arrayOf(MIME_AUDIO, MIME_VIDEO))
        }
    }

    /** Idle and visible only where the controller can broadcast; hidden, not disabled, otherwise. */
    fun render(
        controller: BroadcastSourceController,
        binding: ActivityBroadcastControlBinding,
        state: BroadcastState,
    ) {
        val visible = controller.isAvailable && state !is BroadcastState.Live
        binding.btnBroadcastFile.visibility = if (visible) View.VISIBLE else View.GONE
    }

    fun onDetach() {
        filePickerLauncher = null
    }

    private companion object {
        const val MIME_AUDIO = "audio/*"
        const val MIME_VIDEO = "video/*"
    }
}
