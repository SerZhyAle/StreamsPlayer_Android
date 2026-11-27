package com.sza.streamsplayer.domain.remotecontrol.verbs

import android.content.Context
import android.content.Intent
import android.os.Process
import com.google.gson.JsonObject
import com.sza.streamsplayer.R
import com.sza.streamsplayer.broadcast.BroadcastSourceController
import com.sza.streamsplayer.broadcast.BroadcastState
import com.sza.streamsplayer.domain.remotecontrol.RemoteCommandAnswer
import com.sza.streamsplayer.domain.remotecontrol.RemoteConfirm
import com.sza.streamsplayer.domain.remotecontrol.RemoteRiskClass
import com.sza.streamsplayer.domain.remotecontrol.RemoteVerbExit
import com.sza.streamsplayer.domain.remotecontrol.RemoteVerbHandler
import com.sza.streamsplayer.domain.remotecontrol.RemoteVerbSpec
import com.sza.streamsplayer.ui.player.AudioPlaybackService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/**
 * `quit`: a clean close of the app. This product runs no file operation and no recorder that a close could cut,
 * so the answer is always `done`. The close itself runs only after the answer is on the wire, in the order of the
 * full exit: audio playback first (a live foreground service would make the system restart the process), then the
 * ordered end of a live broadcast so its viewers see an end and not a lost connection, then the process.
 */
class QuitRemoteVerb @Inject constructor(
    @ApplicationContext private val context: Context,
    private val broadcast: BroadcastSourceController,
) : RemoteVerbHandler {
    override val spec: RemoteVerbSpec = SPEC

    override fun describe(context: Context, args: JsonObject): String =
        context.getString(R.string.remote_command_verb_quit)

    override suspend fun run(args: JsonObject): RemoteCommandAnswer = RemoteCommandAnswer.done()

    override suspend fun afterAnswer(answer: RemoteCommandAnswer) {
        if (answer.status != RemoteCommandAnswer.STATUS_DONE) return
        if (AudioPlaybackService.isRunning) context.stopService(Intent(context, AudioPlaybackService::class.java))
        if (broadcast.state.value is BroadcastState.Live) {
            broadcast.stop()
            withTimeoutOrNull(BROADCAST_END_WAIT_MS) {
                broadcast.state.first { it !is BroadcastState.Live }
            }
        }
        Process.killProcess(Process.myPid())
    }

    companion object {
        /** How long the close waits for a live broadcast to end in order before the process goes (the donor's 4 s). */
        private const val BROADCAST_END_WAIT_MS = 4_000L

        val SPEC = RemoteVerbSpec(
            name = "quit",
            summary = "Close the app cleanly; a live broadcast is ended in order first.",
            riskClass = RemoteRiskClass.SAFE,
            confirm = RemoteConfirm.GRANT,
            coldStart = RemoteVerbSpec.COLD_START_ONESHOT,
            exitCodes = listOf(RemoteVerbExit(RemoteCommandAnswer.EXIT_OK, "the app closes")),
        )
    }
}
