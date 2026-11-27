package com.sza.streamsplayer.ui.streams

import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.sza.streamsplayer.R
import com.sza.streamsplayer.data.exchange.ExchangeConnectionString
import com.sza.streamsplayer.data.exchange.formatUserMessage
import com.sza.streamsplayer.data.local.db.StreamSourceEntity
import com.sza.streamsplayer.databinding.DialogAddStreamBinding
import com.sza.streamsplayer.domain.model.StreamTrackLanguage
import com.sza.streamsplayer.domain.usecase.streams.StreamMediaKindClassifier
import com.sza.streamsplayer.domain.usecase.streams.StreamTrackPreferenceUseCase
import com.sza.streamsplayer.ui.common.help.DialogHelpEntryManager
import com.sza.streamsplayer.ui.dialog.DialogKeyboardDelegate
import com.sza.streamsplayer.util.showBoundToHost
import kotlinx.coroutines.launch
import java.net.URI

/**
 * Edit-a-channel dialog ported from FMS_A S1500/S1144/S1145, preserving SP's inline URL & FMSEXCH
 * validation and per-channel audio/subtitle track preference rows.
 */
object StreamEditDialog {

    class Callbacks(
        val readTrackPreference: suspend (String) -> StreamTrackPreferenceUseCase.TrackPreference?,
        val writeTrackPreference: (String, String?, String?, Boolean?) -> Unit,
        val onEdit: (StreamSourceEntity, String, String?, String?, String?) -> Unit,
    )

    fun kindOptionOf(source: StreamSourceEntity): String = when (source.mediaKind) {
        "AUDIO" -> "AUDIO"
        "VIDEO" -> "VIDEO"
        else -> "AUTO"
    }

    fun show(activity: AppCompatActivity, source: StreamSourceEntity, callbacks: Callbacks) {
        if (activity.isFinishing || activity.isDestroyed) return
        val binding = DialogAddStreamBinding.inflate(activity.layoutInflater)
        binding.tilUrl.hint = activity.getString(R.string.streams_add_url_hint)
        binding.tilTitle.isVisible = true
        binding.etUrl.setText(source.url)
        binding.etTitle.setText(source.title)
        binding.tilCategory.isVisible = true
        binding.etCategory.setText(source.category)
        binding.mediaKindContainer.isVisible = true
        when (kindOptionOf(source)) {
            "AUDIO" -> binding.toggleMediaKind.check(R.id.btnKindAudio)
            "VIDEO" -> binding.toggleMediaKind.check(R.id.btnKindVideo)
            else -> binding.toggleMediaKind.check(R.id.btnKindAuto)
        }
        var writeTrackPreference = bindTrackPreference(activity, binding, null, callbacks.writeTrackPreference)
        activity.lifecycleScope.launch {
            val stored = callbacks.readTrackPreference(source.url)
            writeTrackPreference = bindTrackPreference(activity, binding, stored, callbacks.writeTrackPreference)
        }
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.streams_edit_dialog_title)
            .setView(binding.root)
            .setPositiveButton(R.string.ok, null)
            .setNegativeButton(R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
                val editedUrl = binding.etUrl.text?.toString().orEmpty().trim()
                if (!validateUrlField(activity, binding, editedUrl)) return@setOnClickListener
                val kindOverride = when (binding.toggleMediaKind.checkedButtonId) {
                    R.id.btnKindAudio -> "AUDIO"
                    R.id.btnKindVideo -> "VIDEO"
                    else -> null
                }
                callbacks.onEdit(
                    source,
                    editedUrl,
                    binding.etTitle.text?.toString(),
                    kindOverride,
                    binding.etCategory.text?.toString(),
                )
                writeTrackPreference(editedUrl)
                dialog.dismiss()
            }
            DialogHelpEntryManager.installButton(dialog, "dialog_add_stream")
        }
        DialogKeyboardDelegate.applyTo(dialog, onHelp = null, helpSurfaceId = "dialog_add_stream") {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.performClick()
        }
        dialog.showBoundToHost(activity)
        binding.etUrl.requestFocus()
    }

    /**
     * Validates a manual channel URL, catching pasted FMSEXCH exchange connection strings with a
     * clear inline error and keeping the dialog open until corrected.
     */
    fun validateUrlField(
        activity: AppCompatActivity,
        binding: DialogAddStreamBinding,
        url: String,
    ): Boolean {
        if (url.startsWith("FMSEXCH", ignoreCase = true)) {
            val outcome = ExchangeConnectionString.parse(url)
            binding.tilUrl.error = outcome.formatUserMessage(activity)
                ?: activity.getString(R.string.exchange_connection_invalid)
            binding.etUrl.requestFocus()
            return false
        }
        val valid = StreamMediaKindClassifier().isSupportedScheme(url) &&
            runCatching { !URI(url).host.isNullOrBlank() }.getOrDefault(false)
        if (!valid) {
            binding.tilUrl.error = activity.getString(R.string.channel_url_invalid)
            binding.etUrl.requestFocus()
            return false
        }
        binding.tilUrl.error = null
        return true
    }

    fun bindTrackPreference(
        activity: AppCompatActivity,
        binding: DialogAddStreamBinding,
        existing: StreamTrackPreferenceUseCase.TrackPreference?,
        write: (String, String?, String?, Boolean?) -> Unit,
    ): (String) -> Unit {
        val languages = listOf(
            activity.getString(R.string.language_default),
            activity.getString(R.string.language_english),
            activity.getString(R.string.language_russian),
            activity.getString(R.string.language_ukrainian),
        )
        val subtitleStates = listOf(
            activity.getString(R.string.language_default),
            activity.getString(R.string.stream_channel_subtitles_on),
            activity.getString(R.string.subtitle_off),
        )
        binding.rowChannelAudioLanguage.setEntries(languages)
        binding.rowChannelSubtitleLanguage.setEntries(languages)
        binding.rowChannelSubtitles.setEntries(subtitleStates)
        binding.rowChannelAudioLanguage.setSelection(
            StreamTrackLanguage.fromIsoCode(existing?.audioLang).ordinal
        )
        binding.rowChannelSubtitleLanguage.setSelection(
            StreamTrackLanguage.fromIsoCode(existing?.subtitleLang).ordinal
        )
        binding.rowChannelSubtitles.setSelection(
            when (existing?.subtitlesEnabled) {
                true -> 1
                false -> 2
                null -> 0
            }
        )

        return { url ->
            val audioIndex = binding.rowChannelAudioLanguage.getSelectedIndex().coerceAtLeast(0)
            val subtitleIndex = binding.rowChannelSubtitleLanguage.getSelectedIndex().coerceAtLeast(0)
            val audioIso = StreamTrackLanguage.entries[audioIndex].isoCodeOrNull()
            val subtitleIso = StreamTrackLanguage.entries[subtitleIndex].isoCodeOrNull()
            val subtitlesEnabled = when (binding.rowChannelSubtitles.getSelectedIndex()) {
                1 -> true
                2 -> false
                else -> null
            }
            write(url, audioIso, subtitleIso, subtitlesEnabled)
        }
    }
}
