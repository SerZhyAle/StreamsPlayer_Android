package com.sza.streamsplayer.ui.common.help

import android.app.Dialog
import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.annotation.IdRes
import androidx.appcompat.widget.TooltipCompat
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager
import com.sza.streamsplayer.R
import com.sza.streamsplayer.databinding.ViewDialogHelpButtonBinding

/**
 * The help of a dialog (contract `CONTEXT-HELP` 0.2 items A and E): F1 and the "?" of the title row
 * open the help the map gives the dialog's own surface id - the parent's page for an `inherit` row.
 *
 * A dialog the map does not name gets neither. The host screen's page is never borrowed as a fallback:
 * a confirmation is `none` by rule 4, and the key and the button must give the same answer (rule 3).
 */
object DialogHelpEntryManager {

    /** [explicitId] when given, else the class name of the [DialogFragment] that owns [dialog], else null. */
    fun surfaceIdOf(dialog: Dialog, explicitId: String?): String? =
        explicitId ?: activityOf(dialog.context)?.supportFragmentManager
            ?.let { ownerOf(dialog, it) }?.javaClass?.simpleName

    /** Opens the help of [surfaceId] and returns true, or returns false and opens nothing. */
    fun openHelp(dialog: Dialog, surfaceId: String?): Boolean {
        val activity = activityOf(dialog.context)
        if (surfaceId == null || activity == null) return false
        if (!HelpOpenManager.hasHelp(activity, surfaceId)) return false
        HelpOpenManager.open(activity, surfaceId)
        return true
    }

    /**
     * Shows the "?" of a shown [dialog] when [surfaceId] has a page: the `btnDialogHelp` slot of the
     * dialog's own layout, else a button appended to the platform title row of a titled builder dialog.
     */
    fun installButton(dialog: Dialog, surfaceId: String?) {
        val decor = dialog.window?.peekDecorView() ?: return
        val available = surfaceId != null && HelpOpenManager.hasHelp(dialog.context, surfaceId)
        val button = decor.findHostView(R.id.btnDialogHelp) ?: if (available) appendToTitleRow(decor) else null
        button ?: return
        button.visibility = if (available) View.VISIBLE else View.GONE
        TooltipCompat.setTooltipText(button, HelpTooltipManager.tooltipText(dialog.context))
        val open = debouncedOpener(dialog, surfaceId)
        button.setOnClickListener { open() }
    }

    fun debouncedOpener(dialog: Dialog, surfaceId: String?): () -> Unit {
        var lastOpenAt = 0L
        return {
            val now = SystemClock.uptimeMillis()
            if (now - lastOpenAt >= DOUBLE_TAP_WINDOW_MS) {
                lastOpenAt = now
                openHelp(dialog, surfaceId)
            }
        }
    }

    /**
     * For a shown dialog that does not use the keyboard delegate: the button plus an F1-only key listener.
     */
    fun attach(dialog: Dialog, surfaceId: String?) {
        installButton(dialog, surfaceId)
        if (surfaceId == null || !HelpOpenManager.hasHelp(dialog.context, surfaceId)) return
        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_F1 && event.action == KeyEvent.ACTION_UP) openHelp(dialog, surfaceId)
            keyCode == KeyEvent.KEYCODE_F1
        }
    }

    fun activityOf(context: Context): FragmentActivity? {
        var current: Context? = context
        while (current != null && current !is FragmentActivity) {
            current = (current as? ContextWrapper)?.baseContext
        }
        return current as? FragmentActivity
    }

    private fun ownerOf(dialog: Dialog, manager: FragmentManager): DialogFragment? =
        manager.fragments.firstNotNullOfOrNull { fragment ->
            (fragment as? DialogFragment)?.takeIf { it.dialog === dialog }
                ?: ownerOf(dialog, fragment.childFragmentManager)
        }

    private fun appendToTitleRow(decor: View): View? {
        val row = decor.findHostView(androidx.appcompat.R.id.title_template) as? LinearLayout
        val usable = row != null && row.orientation == LinearLayout.HORIZONTAL && row.isTitleShown()
        if (!usable) return null
        row.findHostView(androidx.appcompat.R.id.alertTitle)?.let { title ->
            title.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        return ViewDialogHelpButtonBinding.inflate(LayoutInflater.from(row.context), row, true).root
    }

    private fun View.findHostView(@IdRes id: Int): View? = findViewById(id)

    private fun View.isTitleShown(): Boolean =
        visibility == View.VISIBLE && (parent as? View)?.visibility == View.VISIBLE

    private const val DOUBLE_TAP_WINDOW_MS = 600L
}
