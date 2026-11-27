package com.sza.streamsplayer.domain.remotecontrol.verbs

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.gson.JsonObject
import com.sza.streamsplayer.R
import com.sza.streamsplayer.data.local.db.StreamSourceEntity
import com.sza.streamsplayer.data.repository.StreamSourceRepository
import com.sza.streamsplayer.data.util.StreamUrlNormalizer
import com.sza.streamsplayer.domain.model.StreamResumeState
import com.sza.streamsplayer.domain.remotecontrol.RemoteArgKind
import com.sza.streamsplayer.domain.remotecontrol.RemoteCommandAnswer
import com.sza.streamsplayer.domain.remotecontrol.RemoteConfirm
import com.sza.streamsplayer.domain.remotecontrol.RemoteRiskClass
import com.sza.streamsplayer.domain.remotecontrol.RemoteVerbExit
import com.sza.streamsplayer.domain.remotecontrol.RemoteVerbHandler
import com.sza.streamsplayer.domain.remotecontrol.RemoteVerbReturn
import com.sza.streamsplayer.domain.remotecontrol.RemoteVerbSpec
import com.sza.streamsplayer.domain.repository.StreamResumeStateRepository
import com.sza.streamsplayer.ui.player.AudioPlaybackService
import com.sza.streamsplayer.ui.player.helpers.AudioServiceController
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URI
import java.util.concurrent.ExecutionException
import javax.inject.Inject
import kotlin.coroutines.resume

/**
 * `stream-next`: switches playback to the next pinned audio channel (wrapping around), or starts the first pinned
 * audio channel when nothing or an unpinned stream is active.
 */
class StreamNextRemoteVerb internal constructor(
    private val switcher: StreamChannelSwitcher,
) : RemoteVerbHandler {

    @Inject
    constructor(
        streamSourceRepository: StreamSourceRepository,
        streamResumeStateRepository: StreamResumeStateRepository,
        @ApplicationContext context: Context,
    ) : this(
        StreamChannelSwitcher(
            streamSourceRepository = streamSourceRepository,
            streamResumeStateRepository = streamResumeStateRepository,
            audioGateway = ServiceRemoteAudioSwitchGateway(context),
        ),
    )

    override val spec: RemoteVerbSpec = SPEC

    override fun describe(context: Context, args: JsonObject): String =
        context.getString(R.string.remote_command_verb_stream_next)

    override suspend fun run(args: JsonObject): RemoteCommandAnswer = switcher.switch(step = 1)

    companion object {
        val SPEC = switchVerbSpec(
            name = "stream-next",
            summary = "Switch to the next pinned audio channel and start playing it.",
        )
    }
}

/**
 * `stream-previous`: switches playback to the previous pinned audio channel (wrapping around), or starts the last
 * pinned audio channel when nothing or an unpinned stream is active.
 */
class StreamPreviousRemoteVerb internal constructor(
    private val switcher: StreamChannelSwitcher,
) : RemoteVerbHandler {

    @Inject
    constructor(
        streamSourceRepository: StreamSourceRepository,
        streamResumeStateRepository: StreamResumeStateRepository,
        @ApplicationContext context: Context,
    ) : this(
        StreamChannelSwitcher(
            streamSourceRepository = streamSourceRepository,
            streamResumeStateRepository = streamResumeStateRepository,
            audioGateway = ServiceRemoteAudioSwitchGateway(context),
        ),
    )

    override val spec: RemoteVerbSpec = SPEC

    override fun describe(context: Context, args: JsonObject): String =
        context.getString(R.string.remote_command_verb_stream_previous)

    override suspend fun run(args: JsonObject): RemoteCommandAnswer = switcher.switch(step = -1)

    companion object {
        val SPEC = switchVerbSpec(
            name = "stream-previous",
            summary = "Switch to the previous pinned audio channel and start playing it.",
        )
    }
}

internal interface RemoteAudioSwitchGateway {
    suspend fun currentMediaUri(): String?
    suspend fun play(source: StreamSourceEntity): Boolean
}

internal class StreamChannelSwitcher(
    private val streamSourceRepository: StreamSourceRepository,
    private val streamResumeStateRepository: StreamResumeStateRepository,
    private val audioGateway: RemoteAudioSwitchGateway,
    private val now: () -> Long = System::currentTimeMillis,
) {
    suspend fun switch(step: Int): RemoteCommandAnswer {
        val channels = streamSourceRepository.pinnedSnapshot()
            .filter { it.mediaKind == AUDIO_MEDIA_KIND && !isExchangeAddress(it.url) }
        if (channels.isEmpty()) return RemoteCommandAnswer.targetMissing()

        val activeUrl = audioGateway.currentMediaUri()?.takeIf { it.isNotBlank() }
            ?: streamResumeStateRepository.get()?.takeIf { it.mediaKind == AUDIO_MEDIA_KIND }?.url
        val currentIndex = findChannelIndex(channels, activeUrl)
        val targetIndex = when {
            currentIndex >= 0 -> (currentIndex + step).mod(channels.size)
            step >= 0 -> 0
            else -> channels.lastIndex
        }
        val target = channels[targetIndex]
        if (!audioGateway.play(target)) return RemoteCommandAnswer.busy()

        streamResumeStateRepository.save(
            StreamResumeState(
                url = target.url,
                title = target.title,
                mediaKind = target.mediaKind,
                wasPlaying = true,
                savedAt = now(),
            ),
        )
        return RemoteCommandAnswer.done(
            JsonObject().apply {
                addProperty("channelId", target.id)
                addProperty("title", target.title)
            },
        )
    }

    private fun findChannelIndex(channels: List<StreamSourceEntity>, activeUrl: String?): Int {
        if (activeUrl.isNullOrBlank()) return -1
        val exact = channels.indexOfFirst { it.url == activeUrl }
        if (exact >= 0) return exact
        val activeKey = StreamUrlNormalizer.playlistKey(activeUrl)
        return channels.indexOfFirst { StreamUrlNormalizer.playlistKey(it.url) == activeKey }
    }

    companion object {
        private const val AUDIO_MEDIA_KIND = "AUDIO"
        private const val TUNNEL_SCHEME = "fmsx"
        private const val RELAY_PATH_PREFIX = "/v2/b/"
        private const val RELAY_PATH_SUFFIX = "/stream"

        private fun isExchangeAddress(url: String): Boolean {
            val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return false
            val path = uri.rawPath.orEmpty()
            return uri.scheme.equals(TUNNEL_SCHEME, ignoreCase = true) ||
                (path.startsWith(RELAY_PATH_PREFIX) && path.endsWith(RELAY_PATH_SUFFIX))
        }
    }
}

private class ServiceRemoteAudioSwitchGateway(
    private val context: Context,
) : RemoteAudioSwitchGateway {

    override suspend fun currentMediaUri(): String? {
        if (!AudioPlaybackService.isRunning) return null
        return withContext(Dispatchers.Main) {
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
                                    null
                                }
                                if (continuation.isActive) continuation.resume(connected)
                            },
                            ContextCompat.getMainExecutor(context),
                        )
                    }
                }
                val item = controller?.currentMediaItem
                item?.requestMetadata?.mediaUri?.toString()
                    ?: item?.localConfiguration?.uri?.toString()
            } finally {
                MediaController.releaseFuture(future)
            }
        }
    }

    override suspend fun play(source: StreamSourceEntity): Boolean = withContext(Dispatchers.Main) {
        val controller = AudioServiceController(context)
        withTimeoutOrNull(SESSION_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation {
                    Handler(Looper.getMainLooper()).post { controller.release() }
                }
                controller.playAudioWithMetadata(
                    uri = Uri.parse(source.url),
                    title = source.title,
                ) {
                    // Post release onto the next main-loop turn to avoid releasing mid-callback inside Media3.
                    Handler(Looper.getMainLooper()).post { controller.release() }
                    if (continuation.isActive) continuation.resume(true)
                }
            }
        } == true
    }

    private companion object {
        const val SESSION_TIMEOUT_MS = 3_000L
    }
}

private fun switchVerbSpec(name: String, summary: String): RemoteVerbSpec = RemoteVerbSpec(
    name = name,
    summary = summary,
    riskClass = RemoteRiskClass.READS_USER_DATA,
    confirm = RemoteConfirm.GRANT,
    returns = listOf(
        RemoteVerbReturn("channelId", RemoteArgKind.STRING, "the id of the channel now playing"),
        RemoteVerbReturn("title", RemoteArgKind.STRING, "the title of the channel now playing"),
    ),
    coldStart = RemoteVerbSpec.COLD_START_REFUSE,
    idempotent = false,
    exitCodes = listOf(
        RemoteVerbExit(RemoteCommandAnswer.EXIT_OK, "done"),
        RemoteVerbExit(
            RemoteCommandAnswer.EXIT_NOT_READY,
            "no pinned audio channel is available, or the service did not answer",
        ),
    ),
    since = SWITCH_VERB_SINCE,
)

private const val SWITCH_VERB_SINCE = "1.1"
