package com.sza.streamsplayer.ui.remotecontrol.helpers

import android.content.Context
import android.text.TextUtils
import android.text.format.DateUtils
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.view.isVisible
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.radiobutton.MaterialRadioButton
import com.sza.streamsplayer.R
import com.sza.streamsplayer.core.notification.externalControlLabel
import com.sza.streamsplayer.data.exchange.directory.SftpRendezvousDevice
import com.sza.streamsplayer.domain.remotecontrol.RemoteConsentMode
import com.sza.streamsplayer.domain.remotecontrol.RemoteControllerGrant
import com.sza.streamsplayer.domain.remotecontrol.RemoteRiskClass
import com.sza.streamsplayer.domain.remotecontrol.RemoteVerbSpec
import com.sza.streamsplayer.ui.common.widget.CollapsibleSectionHeader
import com.sza.streamsplayer.ui.settings.helpers.RemoteCommandLogText

internal interface RemoteControllerChoiceListener {
    fun grant(deviceId: String, enabled: Boolean)
    fun choose(deviceId: String, risk: RemoteRiskClass, mode: RemoteConsentMode?)
}

internal class RemoteControllerRowView(
    private val context: Context,
    private val deviceId: String,
    commands: List<RemoteVerbSpec>,
    listener: RemoteControllerChoiceListener,
) {
    val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val header = CollapsibleSectionHeader(context)
    private val grantSwitch = MaterialCheckBox(context)
    private val classes = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val error = TextView(context).apply { setText(R.string.external_control_save_failed) }
    private var foldedBeforeBind = false
    private var initialized = false
    private val rows = RemoteRiskClass.entries.mapNotNull { risk ->
        val verbs = commands.filter { it.riskClass == risk }
        if (verbs.isEmpty()) {
            null
        } else {
            risk to ExternalControlClassRow(context, risk, verbs) { mode ->
                listener.choose(deviceId, risk, mode)
            }
        }
    }.toMap()

    init {
        root.addView(header)
        root.addView(grantSwitch)
        root.addView(classes)
        root.addView(error)
        grantSwitch.setText(R.string.external_control_allow_device)
        grantSwitch.setOnClickListener {
            val requested = grantSwitch.isChecked
            grantSwitch.isChecked = !requested
            if (requested) header.setExpanded(true)
            listener.grant(deviceId, requested)
        }
        rows.values.forEach { classes.addView(it.root) }
        header.setOnExpandedChangeListener {
            foldedBeforeBind = !it
            classes.isVisible = it && grantSwitch.isChecked
        }
    }

    fun bind(device: SftpRendezvousDevice, grant: RemoteControllerGrant?, failed: Boolean) {
        val presence = if (device.isOnline) {
            context.getString(R.string.external_control_online)
        } else {
            context.getString(
                R.string.external_control_offline_since,
                DateUtils.formatDateTime(
                    context,
                    device.updatedAtMs,
                    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME
                ),
            )
        }
        header.setTitle(
            context.getString(
                R.string.external_control_device_label,
                device.deviceName,
                context.getString(program(device)),
                presence,
            )
        )
        val allowLabel = context.getString(R.string.external_control_allow_device)
        grantSwitch.contentDescription = "$allowLabel, ${device.deviceName}"
        grantSwitch.isChecked = grant != null
        if (!initialized) {
            foldedBeforeBind = grant == null
            header.setExpanded(!foldedBeforeBind, notify = false)
            initialized = true
        }
        classes.isVisible = grant != null && !foldedBeforeBind
        rows.forEach { (risk, row) -> row.bind(grant?.modeFor(risk)) }
        error.isVisible = failed
    }

    // A program is named on a screen as DEVICE-EXCHANGE item CX names it, never by a registry label.
    @StringRes
    private fun program(device: SftpRendezvousDevice): Int = when (device.product) {
        "fms-android", "fms-wear" -> R.string.external_control_program_fms_android
        "fms-windows" -> R.string.external_control_program_fms_windows
        "fms-web" -> R.string.external_control_program_fms_web
        "streamsplayer-android", "streamsplayer-wear" -> R.string.external_control_program_streamsplayer_android
        "streamsplayer-windows" -> R.string.external_control_program_streamsplayer_windows
        "cyrflip-windows" -> R.string.external_control_program_cyrflip
        else -> R.string.external_control_program_other
    }
}

private class ExternalControlClassRow(
    context: Context,
    risk: RemoteRiskClass,
    verbs: List<RemoteVerbSpec>,
    onChoice: (RemoteConsentMode?) -> Unit,
) {
    val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val choices = RadioGroup(context).apply { orientation = RadioGroup.VERTICAL }
    private val ids = mutableMapOf<RemoteConsentMode?, Int>()
    private var selected: RemoteConsentMode? = null

    init {
        val classLabel = context.getString(risk.externalControlLabel())
        root.addView(
            TextView(context).apply {
                text = classLabel
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleSmall)
            }
        )
        root.addView(
            TextView(context).apply {
                text = verbs.joinToString(", ") { RemoteCommandLogText.summary(context, it.name, it.summary) }
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
        )
        val labels = linkedMapOf(
            null to R.string.external_control_no_access,
            RemoteConsentMode.ASK to R.string.external_control_ask,
            RemoteConsentMode.ALWAYS to R.string.external_control_always,
        )
        labels.forEach { (mode, label) ->
            val button = MaterialRadioButton(context).apply {
                id = View.generateViewId()
                setText(label)
                contentDescription = "$classLabel, $text"
                setOnClickListener {
                    bind(selected)
                    if (mode != selected) onChoice(mode)
                }
            }
            choices.addView(button)
            ids[mode] = button.id
        }
        ids.values.zipWithNext().forEach { (previous, next) ->
            choices.findViewById<View>(previous).nextFocusDownId = next
            choices.findViewById<View>(next).nextFocusUpId = previous
        }
        root.addView(choices)
    }

    fun bind(mode: RemoteConsentMode?) {
        selected = mode
        choices.check(ids.getValue(mode))
    }
}
