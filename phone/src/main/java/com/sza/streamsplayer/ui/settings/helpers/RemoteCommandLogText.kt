package com.sza.streamsplayer.ui.settings.helpers

import android.content.Context
import android.text.format.DateUtils
import androidx.annotation.StringRes
import androidx.core.text.BidiFormatter
import com.sza.streamsplayer.R
import com.sza.streamsplayer.domain.remotecontrol.RemoteCommandAnswer
import com.sza.streamsplayer.domain.remotecontrol.RemoteCommandLogEntry

/**
 * One line of the on-device command log in the person's words. A verb or outcome this build does not know is
 * named generically, never printed raw: the log holds text a controller chose, and only the sender's id of an
 * opened box is shown beside its name.
 */
internal object RemoteCommandLogText {

    private const val TIME_FLAGS =
        DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH

    fun line(context: Context, entry: RemoteCommandLogEntry): String {
        val time = DateUtils.formatDateTime(context, entry.timeMillis, TIME_FLAGS)
        val outcome = context.getString(outcomeRes(entry.status, entry.reason))
        val deviceName = BidiFormatter.getInstance().unicodeWrap(entry.controllerName ?: entry.deviceId)
        if (!entry.verified) {
            return context.getString(R.string.external_control_log_sealed_line, time, deviceName, outcome)
        }
        val verb = summary(context, entry.verb, context.getString(R.string.remote_control_log_verb_unknown))
        return context.getString(R.string.external_control_log_line, time, deviceName, verb, outcome)
    }

    fun summary(context: Context, verb: String?, fallback: String): String =
        verbRes(verb)?.let(context::getString) ?: fallback

    @StringRes
    private fun verbRes(verb: String?): Int? = when (verb) {
        "commands" -> R.string.remote_command_verb_commands
        "version" -> R.string.remote_command_verb_version
        "status" -> R.string.remote_command_verb_status
        "quit" -> R.string.remote_command_verb_quit
        "playback-stop" -> R.string.remote_command_verb_playback_stop
        "playback-pause" -> R.string.remote_command_verb_playback_pause
        "playback-resume" -> R.string.remote_command_verb_playback_resume
        else -> null
    }

    @StringRes
    private fun outcomeRes(status: String, reason: String?): Int = when (status) {
        RemoteCommandLogEntry.STATUS_SEALED_FAILED -> R.string.external_control_outcome_sealed_failed
        RemoteCommandAnswer.STATUS_DONE -> R.string.external_control_outcome_done
        RemoteCommandAnswer.STATUS_ACCEPTED -> R.string.external_control_outcome_accepted
        RemoteCommandAnswer.STATUS_BUSY -> R.string.external_control_outcome_busy
        RemoteCommandAnswer.STATUS_FAILED -> R.string.external_control_outcome_failed
        else -> when (reason) {
            RemoteCommandAnswer.REASON_NOT_PERMITTED -> R.string.external_control_outcome_not_permitted
            RemoteCommandAnswer.REASON_DECLINED -> R.string.external_control_outcome_declined
            RemoteCommandAnswer.REASON_EXPIRED -> R.string.external_control_outcome_expired
            RemoteCommandAnswer.REASON_UNKNOWN_VERB -> R.string.external_control_outcome_unknown_verb
            RemoteCommandAnswer.REASON_BAD_ARGUMENT -> R.string.external_control_outcome_bad_argument
            else -> R.string.remote_control_outcome_refused
        }
    }
}
