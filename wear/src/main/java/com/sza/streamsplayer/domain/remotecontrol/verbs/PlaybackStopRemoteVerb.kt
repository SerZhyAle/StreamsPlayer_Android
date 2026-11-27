package com.sza.streamsplayer.domain.remotecontrol.verbs

import android.content.Context
import com.google.gson.JsonObject
import com.sza.streamsplayer.domain.remotecontrol.RemoteCommandAnswer
import com.sza.streamsplayer.domain.remotecontrol.RemoteConfirm
import com.sza.streamsplayer.domain.remotecontrol.RemoteRiskClass
import com.sza.streamsplayer.domain.remotecontrol.RemoteVerbHandler
import com.sza.streamsplayer.domain.remotecontrol.RemoteVerbSpec
import com.sza.streamsplayer.wear.R
import com.sza.streamsplayer.wear.service.helpers.WearRemotePlayback
import javax.inject.Inject

/** `playback-stop` on the watch: ends the background audio and pauses an audio screen in front (STRMOB-0200 B5). */
class PlaybackStopRemoteVerb @Inject constructor(
    private val playback: WearRemotePlayback,
) : RemoteVerbHandler {
    override val spec: RemoteVerbSpec = SPEC

    override fun describe(context: Context, args: JsonObject): String =
        context.getString(R.string.remote_command_verb_playback_stop)

    override suspend fun run(args: JsonObject): RemoteCommandAnswer {
        playback.stopAll()
        return RemoteCommandAnswer.done()
    }

    companion object {
        val SPEC = RemoteVerbSpec(
            name = "playback-stop",
            summary = "Stop the audio that plays on this watch; done also when nothing plays.",
            riskClass = RemoteRiskClass.SAFE,
            confirm = RemoteConfirm.GRANT,
        )
    }
}
