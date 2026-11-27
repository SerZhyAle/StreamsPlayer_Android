package com.sza.streamsplayer.wear.ui.remotecontrol

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.sza.streamsplayer.wear.core.notification.RemoteCommandConsentNotifier
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Transparent, no-UI target of the consent notification's Allow and Decline on the watch (REMOTE-CONTROL rule 10), the
 * phone's door in the watch's shape: a notification tap makes the app visible, and Decline takes the same door so both
 * answers share one path.
 */
@AndroidEntryPoint
class RemoteCommandConsentActivity : ComponentActivity() {

    @Inject lateinit var consent: RemoteCommandConsentNotifier

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val key = intent?.getIntExtra(EXTRA_KEY, NO_KEY) ?: NO_KEY
        if (key == NO_KEY) {
            finish()
            return
        }
        val accepted = intent.getBooleanExtra(EXTRA_ACCEPT, false)
        lifecycleScope.launch {
            consent.answer(key, accepted)
            finish()
        }
    }

    companion object {
        private const val EXTRA_KEY = "extra_remote_command_key"
        private const val EXTRA_ACCEPT = "extra_remote_command_accept"
        private const val NO_KEY = -1

        fun intent(context: Context, key: Int, accept: Boolean): Intent =
            Intent(context, RemoteCommandConsentActivity::class.java).apply {
                putExtra(EXTRA_KEY, key)
                putExtra(EXTRA_ACCEPT, accept)
            }
    }
}
