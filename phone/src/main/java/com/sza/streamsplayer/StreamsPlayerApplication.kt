package com.sza.streamsplayer

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import dagger.hilt.android.HiltAndroidApp
import com.sza.streamsplayer.core.playback.RadioStreamBufferConfig
import com.sza.streamsplayer.core.util.errorUnlessCancellation
import com.sza.streamsplayer.domain.repository.SettingsRepository
import com.sza.streamsplayer.domain.usecase.PushWearStreamPinsUseCase
import com.sza.streamsplayer.domain.usecase.streams.MigrateStreamShortcutsUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject
import timber.log.Timber

@HiltAndroidApp
class StreamsPlayerApplication : Application(), Configuration.Provider {
    // S0050: lazy, so a process that never queues a download never builds the factory.
    @Inject lateinit var workerFactory: dagger.Lazy<HiltWorkerFactory>
    @Inject lateinit var pushWearPins: PushWearStreamPinsUseCase
    @Inject lateinit var receiverRuntime: com.sza.streamsplayer.ui.exchange.ExchangeReceiverRuntime
    // S0127: lazy, so the use case is only built on the one start that runs it.
    @Inject lateinit var migrateStreamShortcuts: dagger.Lazy<MigrateStreamShortcutsUseCase>
    // S0129 (S3220): names the end of a camera session served to the watch, for the life of the process.
    @Inject lateinit var announceWatchCameraSessionEnd:
        dagger.Lazy<com.sza.streamsplayer.broadcast.AnnounceWatchCameraSessionEndUseCase>
    // S0159 (DEVICE-EXCHANGE item BD): the kept guests of a broadcast source get each of its broadcasts again.
    @Inject lateinit var exchangePublisher:
        com.sza.streamsplayer.data.exchange.publish.BroadcastExchangePublisher
    @Inject lateinit var broadcastGuests: com.sza.streamsplayer.data.repository.settings.ExchangeGrantRepository
    // STRMOB-0168 (REMOTE-CONTROL rules 3 to 13): answers command-request frames on the held control stream.
    @Inject lateinit var remoteCommands: com.sza.streamsplayer.domain.exchange.RemoteCommandCoordinator
    // STRMOB-0206: lazy so startup mirrors the stored smart-buffering flag off the main thread.
    @Inject lateinit var settingsRepository: dagger.Lazy<SettingsRepository>
    private val wearScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val startupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory.get())
            .build()
    override fun onCreate() {
        super.onCreate()
        // S0049: before any activity inflates, so the first frame already has the chosen theme.
        com.sza.streamsplayer.core.util.ThemeModeStore.applyStored(this)
        com.sza.streamsplayer.core.util.LocaleHelper.restoreForAppCompat(this)
        com.sza.streamsplayer.data.exchange.ExchangeLog.sink = { priority, cause, message ->
            Timber.log(priority, cause, message)
        }
        if (BuildConfig.DEBUG) Timber.plant(object : Timber.DebugTree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
                super.log(priority, tag, com.sza.streamsplayer.data.exchange.BroadcastLogRedactor.redact(message), t)
            }
        })
        exchangePublisher.guestKeeper = broadcastGuests
        pushWearPins.observeAndPush(wearScope)
        receiverRuntime.start(this)
        remoteCommands.start()
        migratePinnedShortcuts()
        observeWatchCameraSessionEnd()
        syncStreamBufferMirror()
    }

    /**
     * STRMOB-0206: mirror the persisted smart-buffering setting into SharedPreferences on startup so
     * synchronous ExoPlayer builders read the user's choice before Settings is ever opened.
     */
    @Suppress("TooGenericExceptionCaught")
    private fun syncStreamBufferMirror() {
        startupScope.launch {
            try {
                val smart = settingsRepository.get().getSettings().first().streamsSmartBuffering
                RadioStreamBufferConfig.syncMirror(this@StreamsPlayerApplication, smart)
            } catch (e: Exception) {
                e.errorUnlessCancellation("StreamsPlayerApplication: failed to sync smart buffering mirror")
            }
        }
    }

    /** S0129: as the donor's startup does, a failure of the observer is logged and ends only the observer. */
    @Suppress("TooGenericExceptionCaught")
    private fun observeWatchCameraSessionEnd() {
        wearScope.launch {
            try {
                announceWatchCameraSessionEnd.get().observe()
            } catch (e: Exception) {
                e.errorUnlessCancellation("StreamsPlayerApplication: the watch camera session observer stopped")
            }
        }
    }

    /**
     * S0127 (S1471): once per process start, off the main thread - one binder call that lists the pinned
     * shortcuts. A real failure is logged and ends the pass (it is idempotent, the next start repeats it);
     * cancellation is rethrown, as the donor's deferred-startup runner does.
     */
    @Suppress("TooGenericExceptionCaught")
    private fun migratePinnedShortcuts() {
        startupScope.launch {
            try {
                migrateStreamShortcuts.get().invoke()
            } catch (e: Exception) {
                e.errorUnlessCancellation("StreamsPlayerApplication: failed to migrate pinned stream shortcuts")
            }
        }
    }
}
