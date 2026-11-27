package com.sza.streamsplayer.wear.ui.remotecontrol

import android.content.Context
import android.text.format.DateUtils
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Text
import com.sza.streamsplayer.data.exchange.directory.DeviceExchangeDeviceRecord
import com.sza.streamsplayer.domain.remotecontrol.RemoteCommandAnswer
import com.sza.streamsplayer.domain.remotecontrol.RemoteCommandLogEntry
import com.sza.streamsplayer.domain.remotecontrol.RemoteConsentMode
import com.sza.streamsplayer.domain.remotecontrol.RemoteControllerGrant
import com.sza.streamsplayer.domain.remotecontrol.RemoteRiskClass
import com.sza.streamsplayer.wear.R
import com.sza.streamsplayer.wear.core.notification.externalControlLabel
import com.sza.streamsplayer.wear.ui.common.StandardWearChip
import com.sza.streamsplayer.wear.ui.common.StandardWearToggleChip
import com.sza.streamsplayer.wear.ui.common.WEAR_LIST_NO_ANCHOR
import com.sza.streamsplayer.wear.ui.common.WearListColumn
import com.sza.streamsplayer.wear.ui.common.WearScreenScaffold
import com.sza.streamsplayer.wear.ui.common.rememberWearListState
import com.sza.streamsplayer.wear.ui.common.wearBoundedViewportInset
import com.sza.streamsplayer.wear.ui.common.wearClockClearedContentPadding
import kotlinx.coroutines.delay
import timber.log.Timber

/** The three-way choice of a class row (`WINDOW.md` section 4, T3), mapped one to one onto rules 9 and 10. */
private enum class ClassChoice(@StringRes val label: Int, val mode: RemoteConsentMode?) {
    NO_ACCESS(R.string.external_control_no_access, null),
    ASK(R.string.external_control_ask, RemoteConsentMode.ASK),
    ALWAYS(R.string.external_control_always, RemoteConsentMode.ALWAYS),
}

/**
 * The watch's External control screen (REMOTE-CONTROL rule 18, STRMOB-0200): T1 to T5 in the order and with the words of
 * `WINDOW.md`, one scrolling column. Back is the system swipe; the last row asks the phone for this screen's help,
 * because the watch has no `?` and no F1. A change takes effect at once - there is no Save, Apply or Refresh.
 */
@Composable
internal fun ExternalControlScreen(
    onHelp: () -> Unit,
    viewModel: ExternalControlViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val prompt by viewModel.request.collectAsStateWithLifecycle()
    val log by viewModel.log.collectAsStateWithLifecycle(emptyList())
    var commandsOpen by rememberSaveable { mutableStateOf(false) }
    var fullLog by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val classes = RemoteRiskClass.entries.filter { risk -> viewModel.commands.any { it.riskClass == risk } }

    val listState = rememberWearListState(initialCenterItemIndex = WEAR_LIST_NO_ANCHOR)
    WearScreenScaffold(
        contentPadding = PaddingValues(0.dp),
        scrollState = listState,
        positionIndicator = { PositionIndicator(listState) },
    ) {
        WearListColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = wearBoundedViewportInset()),
            state = listState,
            contentPadding = wearClockClearedContentPadding(),
            centered = false,
        ) {
            item {
                Text(
                    text = stringResource(R.string.external_control_name),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // T1 - This device
            item { SectionTitle(R.string.external_control_t1) }
            item {
                StandardWearToggleChip(
                    label = stringResource(R.string.external_control_switch),
                    checked = state.listening,
                    onCheckedChange = { on ->
                        Timber.d("STRMOB-0200: watch External control listening=%b", on)
                        viewModel.setListening(on)
                    },
                )
            }
            item { Line(stringResource(stateLine(state))) }
            if (state.listening && (state.directory.checked || state.directory.reachable) && (!state.directory.supported || state.directory.signInAgain)) {
                item { Line(stringResource(R.string.external_control_watch_sign_in_hint)) }
            }
            if (ExternalControlViewModel.LISTENING in state.failedRows) {
                item { Line(stringResource(R.string.external_control_save_failed)) }
            }

            // T2 - Waiting for your answer: only while a confirmation of rule 10 is open on this watch.
            prompt?.let { open ->
                item { SectionTitle(R.string.external_control_t2) }
                item {
                    var remaining by remember(open.key) { mutableLongStateOf(open.remainingMillis()) }
                    LaunchedEffect(open.key) {
                        while (remaining > 0L) {
                            delay(SECOND_MS)
                            remaining = open.remainingMillis()
                        }
                    }
                    val seconds = (remaining + SECOND_MS - 1) / SECOND_MS
                    Line(
                        listOf(
                            open.title,
                            open.description,
                            open.kind,
                            stringResource(R.string.external_control_prompt_countdown, seconds.toInt()),
                        ).joinToString("\n"),
                    )
                }
                item {
                    StandardWearChip(
                        label = stringResource(R.string.external_control_decline),
                        onClick = { viewModel.answer(open.key, false) },
                        primary = false,
                    )
                }
                item {
                    StandardWearChip(
                        label = stringResource(R.string.external_control_allow),
                        onClick = { viewModel.answer(open.key, true) },
                    )
                }
            }

            // T3 - Who can control this device
            item { SectionTitle(R.string.external_control_t3) }
            val devices = state.directory.devices.takeIf { state.listening }.orEmpty()
            val empty = devicesLine(state)
            if (empty != null) {
                item { Line(stringResource(empty)) }
            }
            for (device in devices) {
                val grant = state.grants.firstOrNull { it.deviceId == device.deviceId }
                item(key = "device-${device.deviceId}") { Line(deviceLabel(context, device)) }
                item(key = "allow-${device.deviceId}") {
                    val allow = stringResource(R.string.external_control_allow_device)
                    StandardWearToggleChip(
                        label = allow,
                        checked = grant != null,
                        onCheckedChange = { viewModel.setGranted(device.deviceId, it) },
                        accessibilityLabel = "$allow, ${device.deviceName}",
                    )
                }
                if (grant != null) {
                    for (risk in classes) {
                        item(key = "class-${device.deviceId}-${risk.wire}") {
                            Line(classLine(context, risk, viewModel.commands.filter { it.riskClass == risk }.map { it.name }))
                        }
                        for (choice in ClassChoice.entries) {
                            item(key = "choice-${device.deviceId}-${risk.wire}-${choice.name}") {
                                val label = stringResource(choice.label)
                                StandardWearToggleChip(
                                    label = label,
                                    checked = choiceOf(grant, risk) == choice,
                                    onCheckedChange = { checked ->
                                        if (checked) viewModel.setClass(device.deviceId, risk, choice.mode)
                                    },
                                    radio = true,
                                    accessibilityLabel = "${context.getString(risk.externalControlLabel())}, $label",
                                )
                            }
                        }
                    }
                }
                if (device.deviceId in state.failedRows) {
                    item(key = "failed-${device.deviceId}") {
                        Line(stringResource(R.string.external_control_save_failed))
                    }
                }
            }

            // T4 - Commands this program accepts: collapsed when the screen opens, read-only.
            item {
                StandardWearChip(
                    label = stringResource(R.string.external_control_t4),
                    onClick = { commandsOpen = !commandsOpen },
                    primary = false,
                )
            }
            if (commandsOpen) {
                for (spec in viewModel.commands) {
                    item(key = "command-${spec.name}") {
                        Line(
                            stringResource(
                                R.string.external_control_command_class,
                                WearRemoteCommandLogText.summary(context, spec.name, spec.summary),
                                stringResource(spec.riskClass.externalControlLabel()),
                            ),
                        )
                    }
                }
            }

            // T5 - Recent requests: the last 20 lines newest first, the whole log on demand, never a Clear.
            item { SectionTitle(R.string.external_control_t5) }
            val visible = (if (fullLog) log else log.takeLast(RECENT_LIMIT)).asReversed()
            if (visible.isEmpty()) {
                item { Line(stringResource(R.string.external_control_t5_empty)) }
            }
            visible.forEachIndexed { index, entry ->
                item(key = "log-$index-${entry.timeMillis}") { Line(WearRemoteCommandLogText.line(context, entry)) }
            }
            if (!fullLog && log.size > RECENT_LIMIT) {
                item {
                    StandardWearChip(
                        label = stringResource(R.string.external_control_open_log),
                        onClick = { fullLog = true },
                        primary = false,
                    )
                }
            }

            item { StandardWearChip(label = stringResource(R.string.sp_help), onClick = onHelp, primary = false) }
        }
    }
}

@Composable
private fun SectionTitle(@StringRes title: Int) {
    Text(
        text = stringResource(title),
        style = MaterialTheme.typography.title3,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    )
}

@Composable
private fun Line(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.caption1,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
    )
}

/** T1's one state line, the first of `WINDOW.md` section 4 that holds. */
@StringRes
private fun stateLine(state: ExternalControlState): Int {
    val directory = state.directory
    return when {
        !state.listening -> R.string.external_control_state_off
        !directory.checked && !directory.reachable -> R.string.remote_control_controllers_loading
        !directory.supported -> R.string.external_control_state_no_server
        directory.signInAgain -> R.string.external_control_state_sign_in
        !directory.reachable -> R.string.external_control_state_offline
        else -> R.string.external_control_state_ready
    }
}

/** T3 without a device row: switched off, still loading, unreachable, or no other device of the account. */
@StringRes
private fun devicesLine(state: ExternalControlState): Int? {
    val directory = state.directory
    return when {
        !state.listening -> R.string.external_control_t3_off
        directory.devices.isNotEmpty() -> null
        !directory.checked -> R.string.remote_control_controllers_loading
        directory.supported && !directory.reachable -> R.string.remote_control_controllers_failed
        else -> R.string.external_control_t3_empty
    }
}

private fun choiceOf(grant: RemoteControllerGrant, risk: RemoteRiskClass): ClassChoice = when (grant.modeFor(risk)) {
    null -> ClassChoice.NO_ACCESS
    RemoteConsentMode.ASK -> ClassChoice.ASK
    RemoteConsentMode.ALWAYS -> ClassChoice.ALWAYS
}

private fun deviceLabel(context: Context, device: DeviceExchangeDeviceRecord): String {
    val presence = if (device.isOnline) {
        context.getString(R.string.external_control_online)
    } else {
        context.getString(
            R.string.external_control_offline_since,
            DateUtils.formatDateTime(context, device.updatedAtMs, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME),
        )
    }
    return listOf(device.deviceName, context.getString(programOf(device.product)), presence).joinToString("\n")
}

/** The class name, and under it the summaries of this program's remote verbs of that class, at most one line. */
private fun classLine(context: Context, risk: RemoteRiskClass, verbs: List<String>): String {
    val summaries = verbs.joinToString(", ") { WearRemoteCommandLogText.summary(context, it, it) }
    val line = if (summaries.length > SUMMARY_LIMIT) summaries.take(SUMMARY_LIMIT).trimEnd() + ".." else summaries
    return context.getString(risk.externalControlLabel()) + "\n" + line
}

/** The program of a device row, named as DEVICE-EXCHANGE item CX names a program on a screen, by its `product`. */
@StringRes
private fun programOf(product: String): Int = when (product) {
    "fms-android", "fms-wear" -> R.string.external_control_program_fms_android
    "fms-windows" -> R.string.external_control_program_fms_windows
    "fms-web" -> R.string.external_control_program_fms_web
    "streamsplayer-android", "streamsplayer-wear" -> R.string.external_control_program_streamsplayer_android
    "streamsplayer-windows" -> R.string.external_control_program_streamsplayer_windows
    "cyrflip-windows" -> R.string.external_control_program_cyrflip
    else -> R.string.external_control_program_other
}

/**
 * One line of the watch's command log in the person's words, the phone's log text in the watch's shape. A verb or
 * outcome this build does not know is named generically, never printed raw: the log holds text a controller chose.
 */
internal object WearRemoteCommandLogText {

    private const val TIME_FLAGS = DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH

    fun line(context: Context, entry: RemoteCommandLogEntry): String {
        val time = DateUtils.formatDateTime(context, entry.timeMillis, TIME_FLAGS)
        val outcome = context.getString(outcomeRes(entry.status, entry.reason))
        val deviceName = entry.controllerName ?: entry.deviceId
        if (!entry.verified) {
            return context.getString(R.string.external_control_log_sealed_line, time, deviceName, outcome)
        }
        val verb = summary(context, entry.verb, context.getString(R.string.remote_control_log_verb_unknown))
        return context.getString(R.string.external_control_log_line, time, deviceName, verb, outcome)
    }

    fun summary(context: Context, verb: String?, fallback: String): String = verbRes(verb)?.let(context::getString) ?: fallback

    @StringRes
    private fun verbRes(verb: String?): Int? = when (verb) {
        "commands" -> R.string.remote_command_verb_commands
        "version" -> R.string.remote_command_verb_version
        "status" -> R.string.remote_command_verb_status
        "quit" -> R.string.remote_command_verb_quit
        "playback-stop" -> R.string.remote_command_verb_playback_stop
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

private const val SECOND_MS = 1_000L
private const val RECENT_LIMIT = 20
private const val SUMMARY_LIMIT = 60
