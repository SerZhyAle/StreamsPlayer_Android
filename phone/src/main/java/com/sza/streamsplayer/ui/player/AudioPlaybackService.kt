package com.sza.streamsplayer.ui.player

import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.SystemClock
import android.os.Looper
import androidx.core.app.ServiceCompat
import com.sza.streamsplayer.core.notification.NotificationIds
import com.sza.streamsplayer.core.playback.StreamFailureSignal
import com.sza.streamsplayer.core.playback.StreamPlaybackFailureReader
import com.sza.streamsplayer.core.playback.resilience.StreamAudioFailure
import com.sza.streamsplayer.core.playback.resilience.StreamEndedOutcome
import com.sza.streamsplayer.core.playback.resilience.StreamEndedRule
import com.sza.streamsplayer.core.playback.resilience.StreamFailureReason
import com.sza.streamsplayer.core.playback.resilience.StreamServiceRetryDecision
import com.sza.streamsplayer.core.playback.resilience.StreamServiceRetryPolicy
import com.sza.streamsplayer.core.playback.resilience.toReason
import com.sza.streamsplayer.data.repository.StreamSourceRepository
import com.sza.streamsplayer.ui.player.helpers.AudioDiagnosticClassifier
import com.sza.streamsplayer.ui.player.helpers.RadioSessionPlayer
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.metadata.icy.IcyInfo
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.sza.streamsplayer.MainActivity
import com.sza.streamsplayer.R
import com.sza.streamsplayer.core.playback.NowPlayingMetadata
import com.sza.streamsplayer.core.playback.RadioStreamBufferConfig
import com.sza.streamsplayer.domain.player.BroadcastDirectoryEnds
import com.sza.streamsplayer.domain.player.BroadcastEndDecision
import com.sza.streamsplayer.domain.player.BroadcastEndPolicy
import com.sza.streamsplayer.domain.player.BroadcastEndedException
import com.sza.streamsplayer.domain.player.BroadcastRemovalHold
import com.sza.streamsplayer.domain.player.BroadcastStopSignal
import com.sza.streamsplayer.domain.usecase.streams.RecordStreamPlayOutcomeUseCase
import com.sza.streamsplayer.player.streaming.createRtspTcpMediaSource
import com.sza.streamsplayer.ui.player.helpers.StreamDataSourceFactoryProvider
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorDto
import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorStore
import com.sza.streamsplayer.data.exchange.BroadcastNoRouteException
import com.sza.streamsplayer.data.exchange.BroadcastPlaybackResolver
import com.sza.streamsplayer.data.exchange.BroadcastRouteRefusal
import com.sza.streamsplayer.ui.player.helpers.BroadcastAudioLoadControl
import com.sza.streamsplayer.ui.player.helpers.BroadcastLivePlayback
import com.sza.streamsplayer.ui.player.helpers.BroadcastNetworkObserver
import com.sza.streamsplayer.ui.player.helpers.BroadcastStoppedNotifier
import com.sza.streamsplayer.ui.exchange.ExchangeReceiverRuntime
import java.io.Closeable
import java.io.IOException
import timber.log.Timber
import javax.inject.Inject

/**
 * Audio-only background playback service using Media3 MediaSessionService.
 * Scope: Handles internet radio streams in the background with media notification and media session.
 */
@AndroidEntryPoint
@UnstableApi
class AudioPlaybackService : MediaSessionService() {

    @Inject
    lateinit var recordStreamPlayOutcome: RecordStreamPlayOutcomeUseCase

    @Inject lateinit var streamSourceRepository: StreamSourceRepository
    @Inject lateinit var sleepTimerManager: com.sza.streamsplayer.core.playback.SleepTimerManager
    @Inject lateinit var descriptorStore: BroadcastDescriptorStore
    @Inject lateinit var playbackResolver: BroadcastPlaybackResolver
    @Inject lateinit var receiverRuntime: ExchangeReceiverRuntime
    @Inject lateinit var broadcastPasswords: com.sza.streamsplayer.domain.repository.BroadcastPasswordStore
    @Inject lateinit var broadcastStreamRepository: com.sza.streamsplayer.data.repository.StreamSourceRepository
    // S0130 (S2881): a watch listening session that records gets its bytes copied here; every other address is told no.
    @Inject lateinit var listenRecordingSinkHolder: com.sza.streamsplayer.core.playback.ListenRecordingSinkHolder
    // FastMediaSorter S4609: the line a broadcast leaves when this service stops it and no window can say why.
    @Inject lateinit var broadcastStoppedNotifier: BroadcastStoppedNotifier
    private var broadcastPassword: String? = null
    private var broadcastPasswordUrl: String? = null
    private var broadcastDescriptor: BroadcastDescriptorDto? = null
    // LIVE-BROADCAST items T and U: the removal hold, its directory watch and the one after-end question in flight.
    private val endHold = BroadcastRemovalHold()
    private var endWatch: Job? = null
    private var endWatchedId: String? = null
    private var endCheckJob: Job? = null
    private var broadcastItem: MediaItem? = null
    private var endpointIndex = 0
    private var broadcastProxy: Closeable? = null
    private var resolutionJob: Job? = null
    private var networkObserver: BroadcastNetworkObserver? = null
    private val recoveryHandler = Handler(Looper.getMainLooper())
    private val streamRetryPolicy = StreamServiceRetryPolicy()
    private val streamRetryRunnable = Runnable { retryCurrentStream() }
    private val autoStopRunnable = Runnable {
        val p = player
        if (p == null || (!p.isPlaying && p.playbackState != Player.STATE_BUFFERING &&
                p.playbackState != Player.STATE_READY)) {
            endFailedPlayback()
        }
    }
    private var lastIcyTitle: String? = null

    // FastMediaSorter S4423: a sink underrun is logged with what the player was doing, so the drain after a
    // pause stays at info level and only an underrun during active playback is a warning.
    private val underrunListener = object : AnalyticsListener {
        override fun onAudioUnderrun(
            eventTime: AnalyticsListener.EventTime,
            bufferSize: Int,
            bufferSizeMs: Long,
            elapsedSinceLastFeedMs: Long
        ) {
            val current = player
            val context = AudioDiagnosticClassifier.classifyUnderrun(
                playWhenReady = current?.playWhenReady == true,
                playbackState = current?.playbackState ?: Player.STATE_IDLE,
                suppressionReason = current?.playbackSuppressionReason ?: Player.PLAYBACK_SUPPRESSION_REASON_NONE,
            )
            Timber.log(
                AudioDiagnosticClassifier.underrunLogPriority(context),
                "AudioPlaybackService: audio underrun context=%s bufferSizeMs=%d elapsedSinceLastFeedMs=%d",
                context.logLabel,
                bufferSizeMs,
                elapsedSinceLastFeedMs
            )
        }
    }

    private val sleepTimerExpiryCallback = {
        Timber.d("AudioPlaybackService: sleep timer expired - stopping audio playback")
        player?.playWhenReady = false
        stopSelf()
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var mediaSession: MediaSession? = null
    private var player: ExoPlayer? = null
    private var currentPlayingUrl: String? = null
    private var successRecorded = false
    private var liveWhilePlaying = false
    private var receiverPlaybackNotified = false

    companion object {
        private const val AUTO_STOP_DELAY_MS = 10_000L
        @Volatile
        var isRunning: Boolean = false

        internal fun hasActiveMediaState(mediaItemCount: Int): Boolean = mediaItemCount > 0

        internal fun shouldStopIdleStartCommand(hasIntent: Boolean, hasActiveMedia: Boolean): Boolean =
            !hasIntent && !hasActiveMedia
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = false
        Timber.d("AudioPlaybackService: onCreate")
        sleepTimerManager.addExpiryCallback(sleepTimerExpiryCallback)

        val audioAttributes = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .build()

        val wakeMode = if (checkSelfPermission(android.Manifest.permission.WAKE_LOCK) == PackageManager.PERMISSION_GRANTED) {
            C.WAKE_MODE_LOCAL
        } else {
            C.WAKE_MODE_NONE
        }

        val dataSourceFactory = StreamDataSourceFactoryProvider.create(
            this,
            openSink = listenRecordingSinkHolder::openSinkFor,
            requestIcyMetadata = true,
        )
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory).setLoadErrorHandlingPolicy(
            RadioStreamBufferConfig.createLoadErrorHandlingPolicy(this),
        )
        // STREAM-BANK 06 section 9: every rtsp:// item - a broadcast with a live configuration and a plain catalog
        // row alike - is built over RTP/TCP; the engine default asks UDP first.
        val broadcastMediaSourceFactory = object : androidx.media3.exoplayer.source.MediaSource.Factory by mediaSourceFactory {
            override fun createMediaSource(mediaItem: MediaItem): androidx.media3.exoplayer.source.MediaSource {
                return if (mediaItem.localConfiguration?.uri?.scheme.equals("rtsp", ignoreCase = true)) {
                    createRtspTcpMediaSource(mediaItem)
                } else mediaSourceFactory.createMediaSource(mediaItem)
            }
        }

        val exo = ExoPlayer.Builder(this)
            .setMediaSourceFactory(broadcastMediaSourceFactory)
            .setLoadControl(BroadcastAudioLoadControl(RadioStreamBufferConfig.createLoadControl(this)))
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(wakeMode)
            .build()

        exo.addAnalyticsListener(underrunListener)
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                Timber.d("AudioPlaybackService: playbackState=%d", playbackState)
                syncRunningState()
                if (playbackState == Player.STATE_READY) {
                    recoveryHandler.removeCallbacks(autoStopRunnable)
                    liveWhilePlaying = exo.isCurrentMediaItemLive || exo.duration == C.TIME_UNSET
                    recordCurrentStreamSuccess()
                    watchBroadcastRemoval()
                } else if (playbackState == Player.STATE_BUFFERING) {
                    recoveryHandler.removeCallbacks(autoStopRunnable)
                } else if (playbackState == Player.STATE_ENDED) {
                    recoveryHandler.removeCallbacks(autoStopRunnable)
                    val judged = judgeBroadcastStop(BroadcastStopSignal.StreamEnded) {
                        if (!scheduleBroadcastReconnect(StreamEndedRule.CONNECTION_LOST)) {
                            broadcastDescriptor?.let { endBroadcastFailure(BroadcastNoRouteException(playbackResolver.refusalOf(it))) }
                        }
                    }
                    if (!judged && !reconnectEndedStream()) {
                        // Donor auto-stop: allow a new track to load before ending the service.
                        recoveryHandler.postDelayed(autoStopRunnable, AUTO_STOP_DELAY_MS)
                    }
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                syncRunningState()
                if (!playWhenReady) {
                    resolutionJob?.cancel()
                    recoveryHandler.removeCallbacks(streamRetryRunnable)
                    streamRetryPolicy.onRetryDropped()
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                Timber.d("AudioPlaybackService: isPlaying=%b", isPlaying)
            }

            override fun onMetadata(metadata: Metadata) {
                for (i in 0 until metadata.length()) {
                    val entry = metadata.get(i)
                    if (entry is IcyInfo) {
                        val rawTitle = entry.title
                        if (!rawTitle.isNullOrBlank()) {
                            applyLiveIcyMetadata(rawTitle)
                        }
                    }
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                syncRunningState()
                val url = mediaItem?.requestMetadata?.mediaUri?.toString()
                    ?: mediaItem?.localConfiguration?.uri?.toString()
                if (url != currentPlayingUrl) {
                    currentPlayingUrl = url
                    lastIcyTitle = null
                    successRecorded = false
                    resetStreamRecovery(mediaItem)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                recoveryHandler.removeCallbacks(autoStopRunnable)
                if (com.sza.streamsplayer.domain.player.BroadcastPlaybackPairs.isPasswordRefusal(error)) {
                    player?.stop()
                    closeBroadcastProxy()
                    serviceScope.launch {
                        when {
                            // S4609: with no window there is nobody to ask, so the refusal waits behind the notice.
                            !receiverRuntime.hasWindow() -> endBroadcastFailure(error)
                            askBroadcastPassword(true) -> restartBroadcast(0)
                            else -> endFailedPlayback()
                        }
                    }
                    return
                }
                if (broadcastDescriptor != null) {
                    // DEVICE-EXCHANGE 7.7 (S4609): a link lost after the broadcast played is a reconnect, which starts
                    // at the top of the list again, paced by the ladder; one that never played walks on to the next.
                    // LIVE-BROADCAST item T: a stop after play is first judged by the one reconnect; only a lost
                    // connection goes on to the ladder.
                    val failure = StreamPlaybackFailureReader.read(error)
                    val judged = judgeBroadcastStop(BroadcastStopSignal.HttpStatus(failure.httpStatus)) {
                        if (!scheduleBroadcastReconnect(failure)) endBroadcastFailure(error)
                    }
                    if (!judged) restartBroadcast(endpointIndex + 1)
                    return
                }
                Timber.w(error, "AudioPlaybackService: player error")
                // STREAM-BANK 2.10 section 2.5 (S0146): this process owns the player, so the status and
                // the certificate verdict are read here; the controller's copy of the error has lost both.
                val failure = StreamPlaybackFailureReader.read(error)
                val decision = streamRetryPolicy.onFailure(failure, SystemClock.elapsedRealtime())
                if (decision is StreamServiceRetryDecision.RetryAfter) {
                    scheduleStreamRetry(decision.delayMs)
                } else {
                    forwardStreamFailure(failure.toReason(), currentPlayingUrl)
                    endFailedPlayback()
                }
            }
        })

        player = exo

        val resumeIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val resumePendingIntent = PendingIntent.getActivity(
            this,
            0,
            resumeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        mediaSession = MediaSession.Builder(this, RadioSessionPlayer(exo))
            .setCallback(object : MediaSession.Callback {
                override fun onAddMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: List<MediaItem>,
                ): ListenableFuture<List<MediaItem>> {
                    val future = SettableFuture.create<List<MediaItem>>()
                    resolutionJob?.cancel()
                    val job = serviceScope.launch {
                        try {
                            val item = mediaItems.singleOrNull()
                            val url = item?.localConfiguration?.uri?.toString()
                                ?: item?.requestMetadata?.mediaUri?.toString()
                            if (broadcastPasswordUrl != url) {
                                broadcastPassword = null
                                broadcastPasswordUrl = url
                            }
                            broadcastDescriptor = url?.let { descriptorStore.getByUrl(it) }
                            broadcastItem = item
                            closeBroadcastProxy()
                            val resolved = if (item != null && broadcastDescriptor != null) {
                                listOf(resolveBroadcastItem(item, 0))
                            } else mediaItems
                            future.set(resolved)
                        } catch (e: Exception) {
                            if (e is kotlinx.coroutines.CancellationException) {
                                future.cancel(false)
                                throw e
                            }
                            closeBroadcastProxy()
                            // S4609: an open that fails with no window to say why leaves the notice as well.
                            if (!receiverRuntime.showPlaybackFailure(e) && broadcastDescriptor != null) {
                                broadcastStoppedNotifier.show(broadcastTitle())
                            }
                            future.setException(e)
                        }
                    }
                    resolutionJob = job
                    future.addListener({ if (future.isCancelled) job.cancel() },
                        com.google.common.util.concurrent.MoreExecutors.directExecutor())
                    return future
                }
            })
            .setSessionActivity(resumePendingIntent)
            .build()

        networkObserver = BroadcastNetworkObserver(this) {
            if (broadcastDescriptor != null && player?.playWhenReady == true) restartBroadcast(0)
        }

        Timber.d("AudioPlaybackService: MediaSession initialized")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val activeMedia = hasActiveMediaState(player?.mediaItemCount ?: 0)
        if (shouldStopIdleStartCommand(hasIntent = intent != null, hasActiveMedia = activeMedia)) {
            Timber.d("STRMOB-0177: AudioPlaybackService idle start with null intent - stopping foreground and self")
            isRunning = false
            receiverPlaybackNotified = false
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            (getSystemService(NOTIFICATION_SERVICE) as? android.app.NotificationManager)
                ?.cancel(NotificationIds.MEDIA_PLAYBACK)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val currentPlayer = mediaSession?.player
        if (currentPlayer == null || !currentPlayer.playWhenReady ||
            currentPlayer.mediaItemCount == 0 ||
            currentPlayer.playbackState == Player.STATE_ENDED
        ) {
            Timber.d("AudioPlaybackService: onTaskRemoved with no active playback - stopping")
            stopSelf()
        }
    }

    override fun onDestroy() {
        broadcastPassword = null
        isRunning = false
        receiverPlaybackNotified = false
        Timber.d("AudioPlaybackService: onDestroy")
        sleepTimerManager.removeExpiryCallback(sleepTimerExpiryCallback)
        recoveryHandler.removeCallbacks(streamRetryRunnable)
        networkObserver?.close()
        closeBroadcastProxy()
        receiverRuntime.playbackStopped()
        serviceScope.cancel()
        recoveryHandler.removeCallbacks(autoStopRunnable)
        player?.removeAnalyticsListener(underrunListener)
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }

    private fun recordCurrentStreamSuccess() {
        val url = currentPlayingUrl ?: return
        streamRetryPolicy.onStreamReady()
        streamRetryPolicy.onCatalogStreamPlaying()
        if (successRecorded) return
        successRecorded = true
        serviceScope.launch {
            val source = streamSourceRepository.getByUrl(url)
            val streamId = source?.id ?: url
            recordStreamPlayOutcome.recordPlaySuccess(streamId)
        }
    }

    /**
     * STREAM-BANK 2.10 section 2.5 (S0146): the screen surfaces a failure the service ended on at once,
     * in the service's words, instead of waiting for its tolerance timer. Sent before the queue is
     * cleared so the controller can still match the url to its station.
     */
    private fun forwardStreamFailure(reason: StreamFailureReason, failedUrl: String?) {
        val url = failedUrl ?: return
        Timber.d("S0146: service forwards stream failure reason=%s", reason)
        mediaSession?.broadcastCustomCommand(StreamFailureSignal.command, StreamFailureSignal.args(reason, url))
    }

    private fun scheduleStreamRetry(delayMs: Long) {
        recoveryHandler.removeCallbacks(streamRetryRunnable)
        recoveryHandler.postDelayed(streamRetryRunnable, delayMs)
    }

    private fun retryCurrentStream() {
        val currentPlayer = player ?: return
        val descriptor = broadcastDescriptor
        when {
            // S1291: the user paused while the retry was pending - reconnecting would resurrect
            // playback behind their back (and re-arm playWhenReady, which also blocks swipe-away).
            !currentPlayer.playWhenReady -> {
                Timber.d("AudioPlaybackService: stream retry dropped - playback paused")
                streamRetryPolicy.onRetryDropped()
            }
            streamRetryPolicy.onRetryDue(SystemClock.elapsedRealtime()) is StreamServiceRetryDecision.GiveUp -> {
                Timber.w("AudioPlaybackService: stream unreachable - stopping service instead of retrying")
                if (descriptor != null) {
                    endBroadcastFailure(BroadcastNoRouteException(playbackResolver.refusalOf(descriptor)))
                } else {
                    forwardStreamFailure(StreamFailureReason.UNREACHABLE, currentPlayingUrl)
                    endFailedPlayback()
                }
            }
            // DEVICE-EXCHANGE 7.7: every reconnect of a broadcast resolves its endpoint list from the top.
            descriptor != null -> restartBroadcast(0)
            else -> {
                if (currentPlayer.playbackState == Player.STATE_ENDED) {
                    // Document 06 section 2.4: a bare prepare() from the ended state is a no-op.
                    currentPlayer.stop()
                    currentPlayer.seekToDefaultPosition()
                }
                currentPlayer.prepare()
                currentPlayer.playWhenReady = true
            }
        }
    }

    /**
     * Document 06 section 2.4 (S0087): a live stream its server closed cleanly reaches the ended state
     * with no error, so the ladder is fed a lost connection. False leaves the ended state to the
     * auto-stop; a spent window ends the session at the retry, as for a thrown failure.
     */
    private fun reconnectEndedStream(): Boolean {
        val decision = StreamEndedRule.decide(
            isBroadcast = broadcastDescriptor != null,
            hasPlayed = successRecorded,
            wasLiveOrDurationUnknown = liveWhilePlaying,
        )
        if (decision != StreamEndedOutcome.RECONNECT) return false
        val retry = streamRetryPolicy.onFailure(StreamEndedRule.CONNECTION_LOST, SystemClock.elapsedRealtime())
        if (retry !is StreamServiceRetryDecision.RetryAfter) return false
        Timber.w("AudioPlaybackService: live stream closed by its server - reconnecting in %d ms", retry.delayMs)
        scheduleStreamRetry(retry.delayMs)
        return true
    }

    private fun syncRunningState() {
        val activeMedia = hasActiveMediaState(player?.mediaItemCount ?: 0)
        isRunning = activeMedia
        if (activeMedia && !receiverPlaybackNotified) {
            receiverPlaybackNotified = true
            serviceScope.launch { receiverRuntime.playbackActive(true) }
        } else if (!activeMedia && receiverPlaybackNotified) {
            receiverPlaybackNotified = false
            receiverRuntime.playbackStopped()
        }
    }

    /**
     * Every failure end of the session. With [notify] a broadcast leaves the stopped notice (S4609): the caller found no
     * window to explain the failure in.
     */
    private fun endFailedPlayback(notify: Boolean = false, ended: Boolean = false) {
        val stoppedTitle = if (notify && broadcastDescriptor != null) broadcastTitle() else null
        Timber.d("STRMOB-0182: service session ended, stopped notice=${stoppedTitle != null}")
        closeBroadcastProxy()
        broadcastDescriptor = null
        endCheckJob?.cancel()
        endWatch?.cancel()
        endWatchedId = null
        endHold.reset()
        recoveryHandler.removeCallbacks(autoStopRunnable)
        recoveryHandler.removeCallbacks(streamRetryRunnable)
        // stopSelf does not destroy a service while the catalog's controller is bound.
        // Drop the failed item explicitly so neither the notification nor the transport
        // keeps an exhausted radio session alive until the user leaves the screen.
        player?.run {
            playWhenReady = false
            stop()
            clearMediaItems()
        }
        syncRunningState()
        stoppedTitle?.let { broadcastStoppedNotifier.show(it, ended) }
        stopSelf()
    }

    /**
     * S4609: a broadcast this service gives up on is explained in the window in front; with none, the runtime keeps the
     * failure and the stopped notice leads the user to it.
     */
    private fun endBroadcastFailure(error: Exception) {
        // LIVE-BROADCAST item U: a removal held while the stream delivered is read at the moment it stops delivering,
        // whatever ended the session here.
        val removed = broadcastDescriptor != null &&
            endHold.atStop(BroadcastStopSignal.HttpStatus(null)) == BroadcastStopSignal.DirectoryRemoved
        val shown = if (removed && error !is BroadcastEndedException) broadcastEnded() else error
        endFailedPlayback(notify = !receiverRuntime.showPlaybackFailure(shown), ended = shown is BroadcastEndedException)
    }

    private fun broadcastEnded() = BroadcastEndedException(
        broadcastItem?.let { it.localConfiguration?.uri?.toString() ?: it.requestMetadata.mediaUri?.toString() },
        broadcastTitle(),
    )

    /**
     * LIVE-BROADCAST item T: a broadcast that played here stopped with [stopSignal]. The one reconnect (or a held
     * removal, item U) tells an end, which ends the session with no further attempt; anything else is [lost]. False
     * when this is no broadcast that played, so the caller keeps its own path.
     */
    private fun judgeBroadcastStop(stopSignal: BroadcastStopSignal, lost: () -> Unit): Boolean {
        val descriptor = broadcastDescriptor ?: return false
        if (!successRecorded) return false
        val signal = endHold.atStop(stopSignal)
        Timber.i("AudioPlaybackService: broadcast stopped - %s (reported %s)", signal, stopSignal)
        Timber.d("STRMOB-0043: audio stop judged, signal=%s", signal)
        endCheckJob?.cancel()
        endCheckJob = serviceScope.launch {
            val answer = if (BroadcastEndPolicy.needsCheck(signal)) {
                withContext(Dispatchers.IO) { playbackResolver.afterEnd(descriptor) }
            } else {
                null
            }
            if (broadcastDescriptor !== descriptor) return@launch
            // An answer that plays is a lost link the ladder resolves again from the top (DEVICE-EXCHANGE 7.7).
            if (BroadcastEndPolicy.decide(signal, answer) == BroadcastEndDecision.Ended) endBroadcastFailure(broadcastEnded())
            else lost()
        }
        return true
    }

    /** A broadcast reached READY: the directory is watched for its removal, held while it delivers (item U). */
    private fun watchBroadcastRemoval() {
        val descriptor = broadcastDescriptor ?: return
        val id = BroadcastDirectoryEnds.broadcastIdOf(descriptor)
        if (id != endWatchedId) {
            endWatchedId = id
            endHold.reset()
            endWatch?.cancel()
            endWatch = id?.let { watched ->
                serviceScope.launch {
                    BroadcastDirectoryEnds.removals(watched).collect { removed ->
                        // Not delivering - the ladder is waiting or the one reconnect is asked: the removal ends it now.
                        if (endHold.onDirectory(removed) && broadcastDescriptor === descriptor) {
                            Timber.i("AudioPlaybackService: broadcast removed while not delivering - ended")
                            endCheckJob?.cancel()
                            endBroadcastFailure(broadcastEnded())
                        }
                    }
                }
            }
        }
        endHold.onDelivering()
    }

    /** The channel's name as the catalog row shows it, else the stored descriptor's title, else the product's name. */
    private fun broadcastTitle(): String =
        broadcastItem?.mediaMetadata?.title?.toString()?.takeIf { it.isNotBlank() }
            ?: broadcastDescriptor?.title?.takeIf { it.isNotBlank() }
            ?: getString(R.string.app_name)

    /**
     * Feeds a lost link of a broadcast that has played to the service ladder; its retry resolves the endpoint list from
     * the top (DEVICE-EXCHANGE 7.7). False when the ladder declines - a hard failure, or its window is spent.
     */
    private fun scheduleBroadcastReconnect(failure: StreamAudioFailure): Boolean {
        val retry = streamRetryPolicy.onFailure(failure, SystemClock.elapsedRealtime())
        Timber.d("STRMOB-0182: broadcast reconnect asked, ladder answered $retry")
        if (retry !is StreamServiceRetryDecision.RetryAfter) return false
        Timber.w("AudioPlaybackService: broadcast link lost - resolving again from the top in %d ms", retry.delayMs)
        scheduleStreamRetry(retry.delayMs)
        return true
    }

    /**
     * A reconnect of a broadcast that has played and found no route - the network is down for a moment - waits on the
     * same ladder instead of ending at the first try; a sealed route without its key never opens by waiting.
     */
    private fun reconnectBroadcastLater(error: Exception): Boolean =
        successRecorded && error is BroadcastNoRouteException &&
            error.refusal != BroadcastRouteRefusal.SEALED_KEYS_MISSING &&
            scheduleBroadcastReconnect(StreamEndedRule.CONNECTION_LOST)

    private suspend fun resolveBroadcastItem(item: MediaItem, startIndex: Int): MediaItem {
        val descriptor = broadcastDescriptor ?: return item
        val resolved = try {
            playbackResolver.resolveNext(descriptor, startIndex, password = broadcastPassword,
                promptUserForCert = receiverRuntime::confirmCertificate)
        } catch (_: com.sza.streamsplayer.domain.player.BroadcastPasswordRequiredException) {
            if (!askBroadcastPassword(false)) throw IOException("Broadcast password entry cancelled")
            playbackResolver.resolveNext(descriptor, startIndex, password = broadcastPassword,
                promptUserForCert = receiverRuntime::confirmCertificate)
        } ?: throw com.sza.streamsplayer.data.exchange.BroadcastNoRouteException(playbackResolver.refusalOf(descriptor))
        endpointIndex = resolved.candidateIndex
        broadcastProxy = resolved.closeableProxy
        return item.buildUpon().setUri(resolved.playUrl)
            .setLiveConfiguration(BroadcastLivePlayback.configuration(resolved.targetLatencyMs)).build()
    }

    private suspend fun askBroadcastPassword(refused: Boolean): Boolean {
        val dto = broadcastDescriptor ?: return false
        val user = dto.auth?.user ?: return false
        val value = receiverRuntime.askBroadcastPassword(refused) ?: return false
        broadcastPassword = value
        val row = broadcastStreamRepository.getByUrl(dto.url)
        return row == null || broadcastPasswords.put(row.id, user, value)
    }

    private fun restartBroadcast(startIndex: Int) {
        val item = broadcastItem ?: return
        val current = player ?: return
        if (!current.playWhenReady) return
        // A network change resolves at once; a reconnect still waiting on the ladder would undo that answer later.
        recoveryHandler.removeCallbacks(streamRetryRunnable)
        resolutionJob?.cancel()
        current.stop()
        closeBroadcastProxy()
        resolutionJob = serviceScope.launch {
            try {
                val resolved = resolveBroadcastItem(item, startIndex)
                if (!current.playWhenReady) {
                    closeBroadcastProxy()
                    return@launch
                }
                current.setMediaItem(resolved)
                current.prepare()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (reconnectBroadcastLater(e)) return@launch
                Timber.d("S0020: audio broadcast endpoints exhausted")
                endBroadcastFailure(e)
            }
        }
    }

    private fun closeBroadcastProxy() {
        broadcastProxy?.close()
        broadcastProxy = null
    }

    private fun resetStreamRecovery(mediaItem: MediaItem?) {
        recoveryHandler.removeCallbacks(streamRetryRunnable)
        liveWhilePlaying = false
        streamRetryPolicy.onStreamChanged(SystemClock.elapsedRealtime())
        val streamUrl = mediaItem?.localConfiguration?.uri?.toString() ?: return
        serviceScope.launch {
            val knownPlayed = streamSourceRepository.getByUrl(streamUrl)?.lastPlayedAt != null
            if (currentPlayingUrl == streamUrl && !successRecorded) {
                streamRetryPolicy.onKnownPlayedBefore(knownPlayed)
            }
        }
    }

    /**
     * S1142: push the live ICY track into the current MediaItem's metadata so the system notification
     * and lock screen show it. Mirrors the video path (StreamPlaybackHelper.updateNowPlayingTitle):
     * media3 treats a same-URI replaceMediaItem as a metadata-only update, so buffering/recovery are
     * untouched. The static station name is carried into the `station` field so it is not lost. Skips
     * a repeated title (anti-flicker) and swallows a malformed-timeline IllegalStateException.
     */
    private fun applyLiveIcyMetadata(rawIcyTitle: String) {
        if (rawIcyTitle == lastIcyTitle) return
        val p = player
        val current = p?.currentMediaItem
        val parsed = NowPlayingMetadata.parse(rawIcyTitle)
        // One combined guard instead of a chain of early returns (detekt ReturnCount).
        if (parsed == null || p == null || current == null) return
        val index = p.currentMediaItemIndex
        // Preserve the station across successive updates: after the first replace the item title holds
        // the song, so read the already-stored station field first and fall back to the initial title.
        val station = current.mediaMetadata.station ?: current.mediaMetadata.title
        val updated = current.buildUpon()
            .setMediaMetadata(
                current.mediaMetadata.buildUpon()
                    .setTitle(parsed.title)
                    .setArtist(parsed.artist)
                    .setStation(station)
                    .build()
            )
            .build()
        try {
            p.replaceMediaItem(index, updated)
            lastIcyTitle = rawIcyTitle
        } catch (e: IllegalStateException) {
            Timber.w(e, "AudioPlaybackService: live ICY metadata update skipped")
        }
    }

}
