package com.sza.streamsplayer.core.playback

import android.content.Context
import androidx.media3.common.C
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import timber.log.Timber
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Centralized radio-stream buffering and recovery limits.
 *
 * Three profiles. Two are selected by the "smart stream buffering" streams setting (default OFF):
 * - OFF: factory ExoPlayer behavior - [DefaultLoadControl] with stock values and the stock load-error
 *   policy, except that a hard failure (rejected certificate, client-error answer) is not retried.
 *   Clean playback runs exactly as a vanilla player.
 * - ON (smart): a 5 s start-up cushion (10 s after a stall, owner-approved wait) plus silent
 *   loader-level reconnects on connectivity errors - buffered audio keeps playing while the loader
 *   retries with 2/4/8 s backoff, instead of the stock 3-fails-then-fatal player restart.
 *
 * The third, LIVE, outranks both while a watch listening session is open: what is being
 * played is happening now beside the watch, so latency is the whole point and a cushion sized for a
 * radio stream would deliver conversation as a recording.
 *
 * Both flags are mirrored into SharedPreferences because players are built synchronously (service
 * onCreate) where the DataStore settings Flow cannot be awaited.
 */
object RadioStreamBufferConfig {

    // Factory DefaultLoadControl values - kept explicit so the smart profile deltas are visible.
    const val MIN_BUFFER_MS = 50_000
    const val MAX_BUFFER_MS = 50_000
    const val BUFFER_FOR_PLAYBACK_MS = 2_500
    const val BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 5_000

    // Smart profile: bigger start-up cushion before the first sample (and after a rebuffer) so a
    // shaky connection has headroom; min/max stay factory - live 1x delivery never fills them anyway.
    const val SMART_BUFFER_FOR_PLAYBACK_MS = 5_000
    const val SMART_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 10_000

    // Live profile: sized for speech arriving in real time rather than for a radio stream.
    const val LIVE_MIN_BUFFER_MS = 1_000
    const val LIVE_MAX_BUFFER_MS = 4_000
    const val LIVE_BUFFER_FOR_PLAYBACK_MS = 250
    const val LIVE_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 500

    const val DIALOG_TIMEOUT_MS = 15_000L
    const val PASSIVE_STATUS_TIMEOUT_MS = 20_000L

    const val BASE_RETRY_DELAY_MS = 2_000L
    const val MAX_RETRY_DELAY_MS = 8_000L

    private const val MIRROR_PREFS = "stream_playback"
    private const val MIRROR_KEY_SMART = "smart_buffering"
    private const val MIRROR_KEY_LIVE_SESSION = "live_session"
    private const val MAX_BACKOFF_SHIFT = 2

    /** Which set of buffer durations the next player build gets. */
    private enum class BufferProfile { STOCK, SMART, LIVE }

    /** Mirror the setting for synchronous reads at player-build time. */
    fun syncMirror(context: Context, smart: Boolean) {
        context.applicationContext.getSharedPreferences(MIRROR_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(MIRROR_KEY_SMART, smart)
            .apply()
    }

    /** Opens or closes the live profile for the next player build. */
    fun syncLiveSessionMirror(context: Context, live: Boolean) {
        context.applicationContext.getSharedPreferences(MIRROR_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(MIRROR_KEY_LIVE_SESSION, live)
            .commit()
    }

    /** Current smart-buffering flag; safe to call on any thread, cheap enough for error-time reads. */
    fun isSmartBuffering(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(MIRROR_PREFS, Context.MODE_PRIVATE)
            .getBoolean(MIRROR_KEY_SMART, false)

    /** True while a watch listening session owns the audio service. */
    fun isLiveSession(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(MIRROR_PREFS, Context.MODE_PRIVATE)
            .getBoolean(MIRROR_KEY_LIVE_SESSION, false)

    fun createLoadControl(context: Context): DefaultLoadControl {
        val profile = profileFor(context)
        Timber.d("Stream load control profile=%s (start=%dms)", profile, startupBufferMs(profile))
        return when (profile) {
            BufferProfile.STOCK -> DefaultLoadControl.Builder().build()
            BufferProfile.SMART -> DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    MIN_BUFFER_MS,
                    MAX_BUFFER_MS,
                    SMART_BUFFER_FOR_PLAYBACK_MS,
                    SMART_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
                )
                .setPrioritizeTimeOverSizeThresholds(true)
                .build()
            BufferProfile.LIVE -> DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    LIVE_MIN_BUFFER_MS,
                    LIVE_MAX_BUFFER_MS,
                    LIVE_BUFFER_FOR_PLAYBACK_MS,
                    LIVE_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
                )
                .setPrioritizeTimeOverSizeThresholds(true)
                .build()
        }
    }

    private fun profileFor(context: Context): BufferProfile = when {
        isLiveSession(context) -> BufferProfile.LIVE
        isSmartBuffering(context) -> BufferProfile.SMART
        else -> BufferProfile.STOCK
    }

    /**
     * Loader-level resilience. Consulted at error time, so flipping the setting takes effect without a
     * player rebuild.
     *
     * A hard failure - an untrusted certificate or a client-error answer - ends the load at the first
     * attempt in both modes: the server's verdict does not change with a retry, and the stock
     * 0/1/2/3 s backoff held the dialog back for about five seconds. The rest follows the mode. Stock:
     * the factory policy. Smart: connectivity errors retry "forever" with capped backoff - the audible
     * result is silence-then-resume instead of a fatal stop - while data/format errors keep the stock
     * give-up threshold.
     */
    fun createLoadErrorHandlingPolicy(context: Context): LoadErrorHandlingPolicy {
        val appContext = context.applicationContext
        return object : DefaultLoadErrorHandlingPolicy() {
            override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long = when {
                isHardFailure(loadErrorInfo.exception) -> {
                    Timber.i("Stream diag: loader gives up at once, attempt #%d (hard)", loadErrorInfo.errorCount)
                    C.TIME_UNSET
                }
                !isSmartBuffering(appContext) -> super.getRetryDelayMsFor(loadErrorInfo)
                isConnectivityError(loadErrorInfo.exception) -> connectivityRetryDelayMs(loadErrorInfo.errorCount)
                loadErrorInfo.errorCount > DEFAULT_MIN_LOADABLE_RETRY_COUNT -> C.TIME_UNSET
                else -> super.getRetryDelayMsFor(loadErrorInfo)
            }

            override fun getMinimumLoadableRetryCount(dataType: Int): Int =
                if (isSmartBuffering(appContext)) Int.MAX_VALUE else super.getMinimumLoadableRetryCount(dataType)
        }
    }

    private fun connectivityRetryDelayMs(errorCount: Int): Long {
        val shift = (errorCount - 1).coerceIn(0, MAX_BACKOFF_SHIFT)
        val delay = (BASE_RETRY_DELAY_MS shl shift).coerceAtMost(MAX_RETRY_DELAY_MS)
        Timber.i("Stream diag: loader retry #%d in %dms (connectivity)", errorCount, delay)
        return delay
    }

    private fun startupBufferMs(profile: BufferProfile): Int = when (profile) {
        BufferProfile.LIVE -> LIVE_BUFFER_FOR_PLAYBACK_MS
        BufferProfile.SMART -> SMART_BUFFER_FOR_PLAYBACK_MS
        BufferProfile.STOCK -> BUFFER_FOR_PLAYBACK_MS
    }

    /**
     * The first link of the cause chain that names a transport failure decides. A client error answer
     * is the server's verdict, not a lost link: a dead channel or an ended broadcast answers 404/410 on
     * every attempt, so retrying it "forever" buffered indefinitely and never reached the player's
     * unavailable dialog. InvalidResponseCodeException is an HttpDataSourceException, hence the
     * explicit exclusion. 408 and 429 are transient by definition and keep the reconnect.
     */
    private fun isConnectivityError(error: Throwable?): Boolean {
        val decisive = decisiveTransportCause(error)
        return decisive != null && !isClientErrorVerdict(decisive)
    }

    /**
     * What no retry can change: the server's certificate is rejected, or the answer is a client
     * error. The certificate check comes first because Media3 wraps a rejected handshake in the same
     * [HttpDataSource.HttpDataSourceException] a dropped link produces, which the smart profile would
     * otherwise reconnect forever.
     */
    private fun isHardFailure(error: Throwable?): Boolean =
        StreamPlaybackFailureReader.isUntrustedCertificate(error) ||
            decisiveTransportCause(error)?.let(::isClientErrorVerdict) == true

    private fun decisiveTransportCause(error: Throwable?): Throwable? =
        generateSequence(error) { it.cause }.firstOrNull { cause ->
            cause is HttpDataSource.HttpDataSourceException ||
                cause is SocketTimeoutException ||
                cause is ConnectException ||
                cause is UnknownHostException
        }

    private fun isClientErrorVerdict(error: Throwable): Boolean {
        val code = (error as? HttpDataSource.InvalidResponseCodeException)?.responseCode ?: return false
        return code in HTTP_CLIENT_ERROR_MIN..HTTP_CLIENT_ERROR_MAX &&
            code != HTTP_REQUEST_TIMEOUT &&
            code != HTTP_TOO_MANY_REQUESTS
    }

    private const val HTTP_CLIENT_ERROR_MIN = 400
    private const val HTTP_CLIENT_ERROR_MAX = 499
    private const val HTTP_REQUEST_TIMEOUT = 408
    private const val HTTP_TOO_MANY_REQUESTS = 429
}
