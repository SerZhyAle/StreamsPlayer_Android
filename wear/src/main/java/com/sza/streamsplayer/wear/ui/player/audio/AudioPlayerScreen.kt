package com.sza.streamsplayer.wear.ui.player.audio

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Text
import com.sza.streamsplayer.wear.R
import com.sza.streamsplayer.wear.domain.playback.WearStreamFailure
import com.sza.streamsplayer.wear.ui.common.*

@Composable
fun AudioPlayerScreen(onBack: () -> Unit, onOpenPhone: (String, String, String) -> Unit,
    viewModel: AudioPlayerViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.onVolumeRefresh() }
    val pinned by viewModel.isPinned.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.onHostStarted() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.onHostStopped() }
    KeepScreenOnEffect(state.holdsDisplay)
    val streamFailure = state.streamFailure
    val failureScrollState = rememberScrollState()
    if (streamFailure != null) {
        // S4473: the block scrolls on its own state (S2754), so the scaffold's indicator follows it.
        WearScreenScaffold(positionIndicator = { PositionIndicator(failureScrollState) }) {
            StreamFailureBlock(
                failure = streamFailure,
                onRetry = viewModel::retryPlayback,
                onBack = onBack,
                scrollState = failureScrollState
            )
        }
        return
    }
    val listState = rememberWearListState(initialCenterItemIndex = WEAR_LIST_NO_ANCHOR)
    val stationName = state.mediaFile?.name.orEmpty()
    val trackSubtitle = audioPlayerTrackSubtitle(stationName, state.trackTitle)
    WearScreenScaffold(
        contentPadding = PaddingValues(0.dp),
        scrollState = listState,
        positionIndicator = { PositionIndicator(listState) }
    ) {
        WearListColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = wearBoundedViewportInset()),
            state = listState,
            contentPadding = wearClockClearedContentPadding(),
            centered = false
        ) {
            item {
                Text(
                    text = stationName,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            trackSubtitle?.let {
                item {
                    Text(
                        text = it,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            state.error?.let { item { Text(it) } }
            state.channelReason?.let { item { StreamChannelNotice(it) } }
            item { StandardWearChip(label = stringResource(if (state.isPlaying) R.string.pause else R.string.play), onClick = viewModel::togglePlayPause) }
            item { StandardWearChip(label = stringResource(R.string.wear_jump_to_live), onClick = viewModel::jumpToLive) }
            item { StandardWearChip(label = stringResource(if (pinned) R.string.wear_player_stream_unpin else R.string.wear_player_stream_pin), onClick = viewModel::togglePin) }
            item { StandardWearChip(label = stringResource(R.string.sp_open_on_phone), onClick = {
                state.mediaFile?.let { onOpenPhone(it.uri.toString(), it.name, "AUDIO") }
            }) }
            item { StandardWearChip(label = stringResource(R.string.previous), onClick = viewModel::skipToPrevious) }
            item { StandardWearChip(label = stringResource(R.string.next), onClick = viewModel::skipToNext) }
            item { StandardWearChip(label = stringResource(R.string.wear_background_playback),
                secondaryLabel = stringResource(if (state.backgroundPlaybackEnabled) R.string.enabled else R.string.disabled),
                onClick = viewModel::toggleBackgroundPlayback) }
            item { Text(stringResource(R.string.wear_audio_volume_level, state.volumeLevel, state.volumeMax)) }
            item { StandardWearChip(label = stringResource(R.string.sp_volume_down), onClick = { viewModel.onVolumeStep(false) }) }
            item { StandardWearChip(label = stringResource(R.string.sp_volume_up), onClick = { viewModel.onVolumeStep(true) }) }
            item { StandardWearChip(label = stringResource(R.string.sp_dim_screen), onClick = viewModel::toggleDimmed) }
            item { StandardWearChip(label = stringResource(R.string.wear_navigate_back), onClick = onBack) }
        }
        if (state.isDimmed) WearDimOverlay(onExit = viewModel::toggleDimmed)
    }
}

/**
 * Returns [trackTitle] only when it carries distinct information beyond [stationName], avoiding a
 * duplicate title line on streams whose ICY metadata repeats the channel name (S0153).
 */
internal fun audioPlayerTrackSubtitle(stationName: String, trackTitle: String?): String? {
    val trimmed = trackTitle?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return trimmed.takeUnless { it.equals(stationName.trim(), ignoreCase = true) }
}

/**
 * S4473: a failed source says so in the module's shared failure text and a stopped producer says it is gone;
 * both offer Retry and Back instead of leaving a paused-looking player behind.
 *
 * STRMOB-0178 (decision recorded in the ticket): an error state's first action must be whole on the first
 * frame without scrolling - a state is one screen of content, not a list. In the block's body style the
 * message plus the Retry chip ran past the state square on a 227 dp watch and Retry was drawn half outside
 * the viewport; the dense style the streams state block already takes (S4136) drops the message to the
 * caption style, and message + Retry fit the square again. Back may still straddle the square bottom on
 * that size; it stays reachable by the swipe-dismiss gesture and by scrolling.
 */
@Composable
private fun StreamFailureBlock(
    failure: WearStreamFailure,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    scrollState: ScrollState
) {
    val ended = failure == WearStreamFailure.ENDED
    WearStateBlock(
        kind = if (ended) WearStateKind.UNAVAILABLE else WearStateKind.ERROR,
        message = if (ended) stringResource(R.string.wear_stream_ended) else null,
        onBack = onBack,
        onRetry = onRetry,
        dense = true,
        scrollState = scrollState
    )
}
