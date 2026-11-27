package com.sza.streamsplayer.ui.remotecontrol

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import com.sza.streamsplayer.R
import com.sza.streamsplayer.databinding.ActivityExternalControlBinding
import com.sza.streamsplayer.ui.common.help.HelpKeys
import com.sza.streamsplayer.ui.common.help.HelpOpenManager
import com.sza.streamsplayer.ui.common.help.HelpSurfaceIds
import com.sza.streamsplayer.ui.common.help.HelpTooltipManager
import com.sza.streamsplayer.ui.remotecontrol.helpers.ExternalControlScreenManager
import dagger.hilt.android.AndroidEntryPoint

/**
 * The External control screen of REMOTE-CONTROL rule 18: a target's sections T1 to T5 (WINDOW.md sections 3 and 4).
 * Not exported and opened by no intent filter: no remote request opens it, changes it or reads it (case R12).
 */
@AndroidEntryPoint
class ExternalControlActivity : AppCompatActivity() {

    private val viewModel: ExternalControlViewModel by viewModels()
    private var screen: ExternalControlScreenManager? = null
    private var _binding: ActivityExternalControlBinding? = null
    private val binding get() = _binding!!

    override fun onCreate(savedInstanceState: Bundle?) {
        com.sza.streamsplayer.core.util.ThemeModeStore.applyThemeOverlay(this)
        super.onCreate(savedInstanceState)
        _binding = ActivityExternalControlBinding.inflate(layoutInflater)
        setContentView(binding.root)
        // The turn of the switch that opened this screen at T3 opens it there once, not again after a rotation.
        if (savedInstanceState != null) intent.removeExtra(EXTRA_OPEN_CONTROLLERS)
        setupToolbar()
        screen = ExternalControlScreenManager(this, binding, viewModel).also {
            it.bind(intent.getBooleanExtra(EXTRA_OPEN_CONTROLLERS, false))
        }
    }

    override fun onDestroy() {
        _binding = null
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        screen?.handleKey(event) == true || HelpKeys.handle(this, helpSurface(), event) || super.dispatchKeyEvent(event)

    private fun setupToolbar() {
        binding.toolbar.inflateMenu(R.menu.menu_help)
        HelpTooltipManager.apply(this, binding.toolbar.menu.findItem(R.id.menu_help))
        binding.toolbar.setOnMenuItemClickListener { item ->
            if (item.itemId == R.id.menu_help) {
                // The help of the section that holds the focus (WINDOW.md section 7).
                HelpOpenManager.open(this, helpSurface())
                true
            } else {
                false
            }
        }
    }

    private fun helpSurface(): String = screen?.focusedHelpSurface() ?: HelpSurfaceIds.EXTERNAL_CONTROL

    companion object {
        private const val EXTRA_OPEN_CONTROLLERS = "open_controllers"

        fun intent(context: Context, openControllers: Boolean = false): Intent =
            Intent(context, ExternalControlActivity::class.java).putExtra(EXTRA_OPEN_CONTROLLERS, openControllers)
    }
}
