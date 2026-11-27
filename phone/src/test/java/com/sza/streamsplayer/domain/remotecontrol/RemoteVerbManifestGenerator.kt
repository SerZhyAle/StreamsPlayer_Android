package com.sza.streamsplayer.domain.remotecontrol

import com.google.gson.GsonBuilder
import com.sza.streamsplayer.domain.remotecontrol.verbs.CommandsRemoteVerb
import com.sza.streamsplayer.domain.remotecontrol.verbs.PlaybackPauseRemoteVerb
import com.sza.streamsplayer.domain.remotecontrol.verbs.PlaybackResumeRemoteVerb
import com.sza.streamsplayer.domain.remotecontrol.verbs.PlaybackStopRemoteVerb
import com.sza.streamsplayer.domain.remotecontrol.verbs.QuitRemoteVerb
import com.sza.streamsplayer.domain.remotecontrol.verbs.StatusRemoteVerb
import com.sza.streamsplayer.domain.remotecontrol.verbs.StreamNextRemoteVerb
import com.sza.streamsplayer.domain.remotecontrol.verbs.StreamPreviousRemoteVerb
import com.sza.streamsplayer.domain.remotecontrol.verbs.VersionRemoteVerb

/**
 * Producer of `docs/cli-commands.json` (REMOTE-CONTROL rule 6): the remote verbs of this product in one manifest,
 * listed from the handlers' own specs; [RemoteVerbManifestTest] fails when the committed file drifts. FastMediaSorter
 * declares its flavor verbs here as data; this product has no flavor verb, so the list is the handlers' alone.
 */
object RemoteVerbManifestGenerator {

    val specs: List<RemoteVerbSpec> = listOf(
        CommandsRemoteVerb.SPEC,
        VersionRemoteVerb.SPEC,
        StatusRemoteVerb.SPEC,
        QuitRemoteVerb.SPEC,
        PlaybackStopRemoteVerb.SPEC,
        PlaybackPauseRemoteVerb.SPEC,
        PlaybackResumeRemoteVerb.SPEC,
        StreamNextRemoteVerb.SPEC,
        StreamPreviousRemoteVerb.SPEC,
    )

    fun render(): String =
        GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(RemoteVerbManifest.render(specs)) + "\n"
}
