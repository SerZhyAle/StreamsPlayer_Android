package com.sza.streamsplayer.wear.di

import com.sza.streamsplayer.data.remotecontrol.RemoteControlRepositoryImpl
import com.sza.streamsplayer.domain.remotecontrol.RemoteConsentPrompter
import com.sza.streamsplayer.domain.remotecontrol.RemoteControlRepository
import com.sza.streamsplayer.domain.remotecontrol.RemoteVerbHandler
import com.sza.streamsplayer.domain.remotecontrol.verbs.CommandsRemoteVerb
import com.sza.streamsplayer.domain.remotecontrol.verbs.PlaybackStopRemoteVerb
import com.sza.streamsplayer.domain.remotecontrol.verbs.QuitRemoteVerb
import com.sza.streamsplayer.domain.remotecontrol.verbs.StatusRemoteVerb
import com.sza.streamsplayer.domain.remotecontrol.verbs.VersionRemoteVerb
import com.sza.streamsplayer.wear.core.notification.RemoteCommandConsentNotifier
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import dagger.multibindings.Multibinds
import javax.inject.Singleton

/** The watch's remote verbs of REMOTE-CONTROL rule 6 (STRMOB-0200); a later verb is one more handler in the set. */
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
}
