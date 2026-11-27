package com.sza.streamsplayer.domain.remotecontrol.verbs

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.gson.JsonObject
import com.sza.streamsplayer.R
import com.sza.streamsplayer.domain.remotecontrol.RemoteCommandAnswer
import com.sza.streamsplayer.domain.remotecontrol.RemoteConfirm
import com.sza.streamsplayer.domain.remotecontrol.RemoteRiskClass
import com.sza.streamsplayer.domain.remotecontrol.RemoteVerbExit
import com.sza.streamsplayer.domain.remotecontrol.RemoteVerbHandler
import com.sza.streamsplayer.domain.remotecontrol.RemoteVerbSpec
import com.sza.streamsplayer.ui.player.AudioPlaybackService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ExecutionException
import javax.inject.Inject
import kotlin.coroutines.resume

/**
 * `playback-pause`: pauses the audio that plays on this phone, through the playback service's own media session -
 * the same path as the pause button of the notification. Done also when nothing plays.
 */
class PlaybackPauseRemoteVerb @Inject constructor(
    @ApplicationContext private val context: Context,
) : RemoteVerbHandler {
    override val spec: RemoteVerbSpec = SPEC

    override fun describe(context: Context, args: JsonObject): String =
        context.getString(R.string.remote_command_verb_playback_pause)

    override suspend fun run(args: JsonObject): RemoteCommandAnswer {
        if (!AudioPlaybackService.isRunning) return RemoteCommandAnswer.done()
        withSessionPlayer(context) { player -> player.pause() } ?: return RemoteCommandAnswer.busy()
        return RemoteCommandAnswer.done()
    }

    companion object {
        val SPEC = RemoteVerbSpec(
            name = "playback-pause",
            summary = "Pause the audio that plays on this phone; done also when nothing plays.",
            riskClass = RemoteRiskClass.SAFE,
            confirm = RemoteConfirm.GRANT,
            exitCodes = listOf(
                RemoteVerbExit(RemoteCommandAnswer.EXIT_OK, "done"),
                RemoteVerbExit(RemoteCommandAnswer.EXIT_NOT_READY, "the playback service did not answer in time"),
            ),
        )
    }
}

/**
 * `playback-resume`: resumes the paused audio of this phone through the playback service's media session. With no
 * audio loaded there is nothing to resume, and the answer is `failed` with `target-missing`.
 */
class PlaybackResumeRemoteVerb @Inject constructor(
    @ApplicationContext private val context: Context,
) : RemoteVerbHandler {
    override val spec: RemoteVerbSpec = SPEC

    override fun describe(context: Context, args: JsonObject): String =
        context.getString(R.string.remote_command_verb_playback_resume)

    override suspend fun run(args: JsonObject): RemoteCommandAnswer {
        if (!AudioPlaybackService.isRunning) return RemoteCommandAnswer.targetMissing()
        val resumed = withSessionPlayer(context) { player ->
            if (player.mediaItemCount == 0) false else { player.play(); true }
        } ?: return RemoteCommandAnswer.busy()
        return if (resumed) RemoteCommandAnswer.done() else RemoteCommandAnswer.targetMissing()
    }

    companion object {
        val SPEC = RemoteVerbSpec(
            name = "playback-resume",
            summary = "Resume the paused audio of this phone; fails when no audio is loaded.",
            riskClass = RemoteRiskClass.SAFE,
            confirm = RemoteConfirm.GRANT,
            exitCodes = listOf(
                RemoteVerbExit(RemoteCommandAnswer.EXIT_OK, "done"),
                RemoteVerbExit(RemoteCommandAnswer.EXIT_NOT_READY, "no audio is loaded, or the service did not answer"),
            ),
        )
    }
}

private const val SESSION_TIMEOUT_MS = 3_000L

/**
 * Connects a short-lived [MediaController] to the playback service, runs [action] on the main thread and releases
 * the controller. Null when the session did not connect within [SESSION_TIMEOUT_MS].
 */
private suspend fun <T> withSessionPlayer(context: Context, action: (Player) -> T): T? = withContext(Dispatchers.Main) {
    val token = SessionToken(context, ComponentName(context, AudioPlaybackService::class.java))
    val future = MediaController.Builder(context, token).buildAsync()
    try {
        val controller = withTimeoutOrNull(SESSION_TIMEOUT_MS) {
            suspendCancellableCoroutine<MediaController?> { continuation ->
                future.addListener(
                    {
                        val connected = try {
                            future.get()
                        } catch (_: ExecutionException) {
                            null
                        } catch (_: java.util.concurrent.CancellationException) {
                            // The future was released by a time-out; the coroutine has already moved on.
                            null
                        }
                        if (continuation.isActive) continuation.resume(connected)
                    },
                    ContextCompat.getMainExecutor(context),
                )
            }
        }
        controller?.let(action)
    } finally {
        MediaController.releaseFuture(future)
    }
}
