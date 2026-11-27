package com.sza.streamsplayer.core.di

import com.sza.streamsplayer.core.notification.RemoteCommandConsentNotifier
import com.sza.streamsplayer.data.remotecontrol.RemoteControlRepositoryImpl
import com.sza.streamsplayer.domain.remotecontrol.RemoteConsentPrompter
import com.sza.streamsplayer.domain.remotecontrol.RemoteControlRepository
import com.sza.streamsplayer.domain.remotecontrol.RemoteVerbHandler
import com.sza.streamsplayer.domain.remotecontrol.verbs.CommandsRemoteVerb
import com.sza.streamsplayer.domain.remotecontrol.verbs.PlaybackPauseRemoteVerb
import com.sza.streamsplayer.domain.remotecontrol.verbs.PlaybackResumeRemoteVerb
import com.sza.streamsplayer.domain.remotecontrol.verbs.PlaybackStopRemoteVerb
import com.sza.streamsplayer.domain.remotecontrol.verbs.QuitRemoteVerb
import com.sza.streamsplayer.domain.remotecontrol.verbs.StatusRemoteVerb
import com.sza.streamsplayer.domain.remotecontrol.verbs.StreamNextRemoteVerb
import com.sza.streamsplayer.domain.remotecontrol.verbs.StreamPreviousRemoteVerb
import com.sza.streamsplayer.domain.remotecontrol.verbs.VersionRemoteVerb
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import dagger.multibindings.Multibinds
import javax.inject.Singleton

/** The remote verbs of REMOTE-CONTROL rule 6; a later verb is one more handler contributed into the same set. */
@Module
@InstallIn(SingletonComponent::class)
abstract class RemoteControlModule {
    @Binds
    @Singleton
    abstract fun bindRemoteControlRepository(impl: RemoteControlRepositoryImpl): RemoteControlRepository

    @Binds
    abstract fun bindRemoteConsentPrompter(impl: RemoteCommandConsentNotifier): RemoteConsentPrompter

    @Multibinds
    abstract fun remoteVerbHandlers(): Set<RemoteVerbHandler>

    @Binds
    @IntoSet
    abstract fun bindCommandsVerb(verb: CommandsRemoteVerb): RemoteVerbHandler

    @Binds
    @IntoSet
    abstract fun bindVersionVerb(verb: VersionRemoteVerb): RemoteVerbHandler

    @Binds
    @IntoSet
    abstract fun bindStatusVerb(verb: StatusRemoteVerb): RemoteVerbHandler

    @Binds
    @IntoSet
    abstract fun bindQuitVerb(verb: QuitRemoteVerb): RemoteVerbHandler

    @Binds
    @IntoSet
    abstract fun bindPlaybackStopVerb(verb: PlaybackStopRemoteVerb): RemoteVerbHandler

    @Binds
    @IntoSet
    abstract fun bindPlaybackPauseVerb(verb: PlaybackPauseRemoteVerb): RemoteVerbHandler

    @Binds
    @IntoSet
    abstract fun bindPlaybackResumeVerb(verb: PlaybackResumeRemoteVerb): RemoteVerbHandler

    @Binds
    @IntoSet
    abstract fun bindStreamNextVerb(verb: StreamNextRemoteVerb): RemoteVerbHandler

    @Binds
    @IntoSet
    abstract fun bindStreamPreviousVerb(verb: StreamPreviousRemoteVerb): RemoteVerbHandler
}
