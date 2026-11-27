package com.sza.streamsplayer.ui.dialog

import android.app.Dialog
import android.view.KeyEvent
import android.widget.AdapterView
import android.widget.CompoundButton
import android.widget.EditText
import com.google.android.material.chip.Chip
import com.sza.streamsplayer.ui.common.help.DialogHelpEntryManager

/**
 * Wires standard keyboard contract onto any [Dialog]:
 *  - Enter  -> [onConfirm], unless the focused view owns Enter itself (see [focusedViewOwnsEnter])
 *  - Escape -> [Dialog.dismiss]
 *  - F1     -> [onHelp] or the dialog's mapped help page via [DialogHelpEntryManager]
 *  - Space  -> toggles focused [CompoundButton] or [Chip] outside text inputs
 */
object DialogKeyboardDelegate {

    fun applyTo(dialog: Dialog, onConfirm: () -> Unit) =
        applyTo(dialog, onHelp = null, helpSurfaceId = null, onConfirm = onConfirm)

    fun applyTo(
        dialog: Dialog,
        onHelp: (() -> Boolean)?,
        helpSurfaceId: String? = null,
        onConfirm: () -> Unit,
    ) {
        if (dialog.isShowing) {
            DialogHelpEntryManager.installButton(dialog, DialogHelpEntryManager.surfaceIdOf(dialog, helpSurfaceId))
        }
        dialog.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_UP) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (focusedViewOwnsEnter(dialog)) {
                        false
                    } else {
                        onConfirm()
                        true
                    }
                }
                KeyEvent.KEYCODE_DPAD_CENTER -> {
                    if (focusedViewOwnsEnter(dialog)) {
                        false
                    } else {
                        onConfirm()
                        true
                    }
                }
                KeyEvent.KEYCODE_ESCAPE -> {
                    dialog.dismiss()
                    true
                }
                KeyEvent.KEYCODE_F1 -> {
                    onHelp?.invoke() == true || openMappedHelp(dialog, helpSurfaceId)
                }
                KeyEvent.KEYCODE_SPACE -> toggleFocusedControl(dialog)
                else -> false
            }
        }
    }

    fun applyToDialogFragment(dialog: Dialog?, onConfirm: () -> Unit) {
        dialog ?: return
        applyTo(dialog, onConfirm)
    }

    fun applyToDialogFragment(
        dialog: Dialog?,
        onHelp: (() -> Boolean)?,
        helpSurfaceId: String? = null,
        onConfirm: () -> Unit,
    ) {
        dialog ?: return
        applyTo(dialog, onHelp, helpSurfaceId, onConfirm)
    }

    private fun focusedViewOwnsEnter(dialog: Dialog): Boolean {
        val focused = dialog.currentFocus ?: return false
        return focused !is EditText && (focused.isClickable || focused is AdapterView<*>)
    }

    private fun openMappedHelp(dialog: Dialog, helpSurfaceId: String?): Boolean =
        DialogHelpEntryManager.openHelp(dialog, DialogHelpEntryManager.surfaceIdOf(dialog, helpSurfaceId))

    private fun toggleFocusedControl(dialog: Dialog): Boolean {
        val focused = dialog.currentFocus ?: return false
        if (focused is EditText) return false
        return when (focused) {
            is CompoundButton,
            is Chip -> {
                focused.performClick()
                true
            }
            else -> false
        }
    }
}
