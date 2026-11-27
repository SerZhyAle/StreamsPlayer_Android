package com.sza.streamsplayer.wear.service.helpers

import android.content.Context
import com.sza.streamsplayer.wear.domain.playback.WearBackgroundSessionState
import com.sza.streamsplayer.wear.service.WearPlaybackService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * How a remote verb stops the sound of this watch (STRMOB-0200). The watch plays a channel from its audio screen while
 * the screen is shown and hands it to [WearPlaybackService] when the screen leaves, so a stop reaches both: the service
 * through its own stop command, and a shown audio screen through [screenStops], which its view model answers with the
 * same pause as the person's own tap.
 */
@Singleton
class WearRemotePlayback @Inject constructor(
    @ApplicationContext private val context: Context,
    private val background: WearBackgroundSessionState,
) {
    private val stops = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** One event per remote stop; only a collecting screen hears it, and nothing is replayed to a later one. */
    val screenStops: SharedFlow<Unit> = stops.asSharedFlow()

    fun stopAll() {
        stops.tryEmit(Unit)
        stopBackground()
    }

    fun stopBackground() {
        if (background.session.value == null) return
        try {
            context.startService(WearPlaybackService.stopIntent(context))
        } catch (e: IllegalStateException) {
            Timber.w(e, "WearRemotePlayback: the playback service could not be told to stop")
        }
    }
}
