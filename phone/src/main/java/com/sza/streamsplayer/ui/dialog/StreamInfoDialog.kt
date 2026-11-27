package com.sza.streamsplayer.ui.dialog

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.text.format.DateFormat
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.sza.streamsplayer.R
import com.sza.streamsplayer.data.util.StreamAddressSecurity
import com.sza.streamsplayer.data.local.db.StreamSourceEntity
import com.sza.streamsplayer.databinding.DialogStreamInfoBinding
import com.sza.streamsplayer.ui.common.help.DialogHelpEntryManager
import com.sza.streamsplayer.ui.dialog.helpers.StreamFormatProbeManager
import com.sza.streamsplayer.ui.dialog.helpers.StreamInfoGroup
import com.sza.streamsplayer.ui.dialog.helpers.StreamInfoProperty
import com.sza.streamsplayer.ui.dialog.helpers.StreamInfoReadout
import com.sza.streamsplayer.ui.dialog.helpers.StreamInfoResources
import com.sza.streamsplayer.ui.dialog.helpers.StreamInfoValue
import com.sza.streamsplayer.ui.dialog.helpers.StreamMeasuredFormats
import com.sza.streamsplayer.ui.dialog.helpers.StreamPropertiesFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Date
import java.util.Locale

/**
 * "About this channel" - what the catalog stores about a channel and what its transmission
 * actually carries, measured once when the window opens (ported from FMS_A S1474, integrated
 * with SP's [StreamAddressSecurity] credential warning on Copy).
 */
@UnstableApi
class StreamInfoDialog(
    context: Context,
    private val entity: StreamSourceEntity?,
    private val url: String,
    private val playingEngine: Player? = null,
    private val lastPlayOutcome: String? = null,
) : Dialog(context) {

    private lateinit var binding: DialogStreamInfoBinding

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var measurement: Job? = null

    private val infoResources = DialogStreamInfoResources(context)
    private val formatter = StreamPropertiesFormatter(infoResources)
    private val probe = StreamFormatProbeManager(context.applicationContext, scope)

    private var shownGroups: List<StreamInfoGroup> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = DialogStreamInfoBinding.inflate(layoutInflater)
        setContentView(binding.root)
        renderStoredGroups()
        binding.streamInfoCopy.setOnClickListener { confirmAndCopyReadout() }
        binding.streamInfoClose.setOnClickListener { dismiss() }
    }

    override fun onStart() {
        super.onStart()
        DialogHelpEntryManager.attach(this, "dialog_stream_info")
        startMeasurement()
    }

    override fun dismiss() {
        stopMeasurement()
        super.dismiss()
    }

    override fun onStop() {
        stopMeasurement()
        super.onStop()
    }

    private fun stopMeasurement() {
        measurement?.cancel()
        measurement = null
        probe.cancel()
    }

    private fun renderStoredGroups() {
        val stored = entity
        if (stored == null) {
            binding.streamInfoNotInCatalog.visibility = View.VISIBLE
            binding.streamInfoCatalogHeading.visibility = View.GONE
            addRows(binding.streamInfoChannelRows, listOf(addressOnlyRow()))
            shownGroups = listOf(addressOnlyGroup())
            return
        }
        val channel = formatter.channelGroup(stored)
        val catalog = formatter.catalogGroup(stored, lastPlayOutcome)
        addRows(binding.streamInfoChannelRows, channel.properties)
        addRows(binding.streamInfoCatalogRows, catalog.properties)
        shownGroups = listOf(channel, catalog)
    }

    private fun startMeasurement() {
        if (measurement != null) return
        binding.streamInfoMeasuredState.visibility = View.VISIBLE
        binding.streamInfoMeasuredState.setText(R.string.stream_info_state_measuring)
        measurement = scope.launch {
            val engine = playingEngine
            val measured = if (engine != null) probe.readFrom(engine) else probe.measure(url)
            renderMeasured(measured)
        }
    }

    private fun renderMeasured(measured: StreamMeasuredFormats) {
        val group = formatter.measuredGroup(measured)
        val nothingReported = group.properties.all { it.value == StreamInfoValue.Unavailable }
        if (nothingReported) {
            binding.streamInfoMeasuredState.setText(R.string.stream_info_state_unavailable)
        } else {
            binding.streamInfoMeasuredState.visibility = View.GONE
        }
        addRows(binding.streamInfoMeasuredRows, group.properties)
        shownGroups = shownGroups + group
    }

    private fun confirmAndCopyReadout() {
        val address = entity?.url ?: url
        if (StreamAddressSecurity.hasCredentials(address)) {
            MaterialAlertDialogBuilder(context)
                .setTitle(R.string.credential_warning_title)
                .setMessage(R.string.credential_warning_message)
                .setPositiveButton(R.string.proceed_anyway) { _, _ -> copyReadout() }
                .setNegativeButton(R.string.action_cancel, null)
                .show()
        } else {
            copyReadout()
        }
    }

    private fun copyReadout() {
        val text = formatter.asPlainText(StreamInfoReadout.Resolved(shownGroups))
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText(infoResources.string(R.string.stream_info_window_title), text))
        Toast.makeText(context, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show()
    }

    private fun addRows(container: ViewGroup, properties: List<StreamInfoProperty>) {
        container.removeAllViews()
        properties.forEach { container.addView(rowView(it)) }
    }

    private fun rowView(property: StreamInfoProperty): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        row.addView(
            TextView(context).apply {
                text = infoResources.string(property.labelRes)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, LABEL_WEIGHT)
            },
        )
        row.addView(
            TextView(context).apply {
                text = displayValue(property.value)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, VALUE_WEIGHT)
            },
        )
        return row
    }

    private fun displayValue(value: StreamInfoValue): String = when (value) {
        is StreamInfoValue.Text -> value.value
        StreamInfoValue.Empty -> infoResources.string(R.string.stream_info_state_empty)
        StreamInfoValue.Unavailable -> infoResources.string(R.string.stream_info_state_unavailable)
    }

    private fun addressOnlyRow(): StreamInfoProperty =
        StreamInfoProperty(R.string.stream_info_label_address, StreamInfoValue.Text(url))

    private fun addressOnlyGroup(): StreamInfoGroup =
        StreamInfoGroup(R.string.stream_info_group_channel, listOf(addressOnlyRow()))

    override fun onDetachedFromWindow() {
        scope.cancel()
        super.onDetachedFromWindow()
    }

    private companion object {
        const val LABEL_WEIGHT = 2f
        const val VALUE_WEIGHT = 3f
    }
}

private class DialogStreamInfoResources(private val context: Context) : StreamInfoResources {

    override fun string(@StringRes resId: Int): String = context.getString(resId)

    override fun dateTime(epochMillis: Long): String {
        val date = Date(epochMillis)
        return "${DateFormat.getMediumDateFormat(context).format(date)} ${DateFormat.getTimeFormat(context).format(date)}"
    }

    override fun pictureSize(width: Int, height: Int): String =
        context.getString(R.string.stream_info_value_picture_size, width, height)

    override fun frameRate(value: Float): String =
        context.getString(R.string.stream_info_value_frame_rate, String.format(Locale.getDefault(), "%.1f", value))

    override fun bitrate(bitsPerSecond: Long): String =
        context.getString(R.string.stream_info_value_bitrate, (bitsPerSecond / BITS_PER_KBIT).toString())

    override fun sampleRate(hertz: Int): String =
        context.getString(R.string.stream_info_value_sample_rate, hertz.toString())

    private companion object {
        const val BITS_PER_KBIT = 1000L
    }
}
