package com.sza.streamsplayer.domain.exchange

import com.sza.streamsplayer.data.exchange.DeviceExchangeEnvelope
import com.sza.streamsplayer.data.exchange.directory.ExchangeBroadcastOpener
import com.sza.streamsplayer.data.exchange.directory.ExchangeE2eTrust
import com.sza.streamsplayer.data.exchange.session.DeviceExchangeControlStream
import com.sza.streamsplayer.data.exchange.session.DeviceExchangeE2eKeyStore
import com.sza.streamsplayer.data.exchange.session.DeviceExchangeWelcome
import com.sza.streamsplayer.data.security.e2e.E2eRecipients
import com.sza.streamsplayer.data.security.e2e.E2eSelf
import com.sza.streamsplayer.domain.remotecontrol.RemoteControlRepository
import com.sza.streamsplayer.wear.data.exchange.WearExchangePresence
import com.sza.streamsplayer.wear.di.ApplicationScope
import com.sza.streamsplayer.wear.domain.playback.WearBackgroundSessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The watch's target half of REMOTE-CONTROL on the wire (DEVICE-EXCHANGE 1.18 item GC), the phone's coordinator of
 * STRMOB-0168 in the watch's shape: the watch holds one control stream for its one exchange entry, so requests arrive
 * through that stream's listener alone. Each is copied at once into its own queue, so a consent prompt holding one
 * request for a minute never blocks the stream's reader. The queue is worked in arrival order and every answer goes
 * back on the control stream, only while that stream's `welcome` lists `command` with `sealed`.
 *
 * A target nobody can reach answers nothing, so while listening is on the coordinator also tells the presence policy to
 * hold the stream while the app is in front or its background audio plays (DEVICE-EXCHANGE item BM).
 */
@Singleton
class RemoteCommandCoordinator @Inject constructor(
    private val stream: DeviceExchangeControlStream,
    private val keys: DeviceExchangeE2eKeyStore,
    private val trust: ExchangeE2eTrust,
    private val answers: RemoteCommandAnswerManager,
    private val repository: RemoteControlRepository,
    private val presence: WearExchangePresence,
    private val background: WearBackgroundSessionState,
    @ApplicationScope private val scope: CoroutineScope,
) {

    private val started = AtomicBoolean(false)
    private val queue = Channel<DeviceExchangeEnvelope>(QUEUE_CAPACITY)

    @Volatile
    private var carriesCommands = false

    private val listener = object : DeviceExchangeControlStream.Listener {
        override fun onSessionOpened(welcome: DeviceExchangeWelcome) {
            carriesCommands = carries(welcome)
        }

        override fun onSessionClosed() {
            carriesCommands = false
        }

        override fun onEnvelope(envelope: DeviceExchangeEnvelope) {
            if (envelope.type != DeviceExchangeEnvelope.TYPE_COMMAND_REQUEST) return
            // A full queue drops the newest: the controller's own time-out answers it, as for a box that does not open.
            if (queue.trySend(envelope).isFailure) {
                Timber.w("RemoteCommandCoordinator: request queue full, a command-request was dropped")
            }
        }
    }

    /** Idempotent: a second call adds no second listener. */
    fun start() {
        if (!started.compareAndSet(false, true)) return
        stream.currentWelcome()?.let { carriesCommands = carries(it) }
        stream.addListener(listener)
        scope.launch(Dispatchers.IO) {
            for (envelope in queue) serve(envelope)
        }
        scope.launch { repository.listening.distinctUntilChanged().collect { presence.commandTarget(it) } }
        scope.launch {
            background.session.map { it != null }.distinctUntilChanged().collect { presence.backgroundPlayback(it) }
        }
    }

    private suspend fun serve(envelope: DeviceExchangeEnvelope) {
        Timber.d("STRMOB-0200: watch command-request taken, stream carries command=%b", carriesCommands)
        val ownDeviceId = stream.entry.value?.deviceId
        if (ownDeviceId == null) {
            Timber.i("RemoteCommandCoordinator: command-request with no exchange entry to open it")
            return
        }
        val reply = answers.answer(envelope) { sealing(ownDeviceId) } ?: return
        val sent = carriesCommands && stream.post(reply.envelope)
        if (!sent) Timber.i("RemoteCommandCoordinator: command-result not sent, no command stream")
        reply.afterAnswer?.invoke()
    }

    /** Read anew for every check, so a controller removed from the account is judged by the trust kept now. */
    private suspend fun sealing(ownDeviceId: String): ExchangeBroadcastOpener.Sealing {
        val trusted = trust.trusted(ownDeviceId)
        val self = keys.existing(ownDeviceId)?.let { E2eSelf(ownDeviceId, it) }
        return ExchangeBroadcastOpener.Sealing(self) { from, fromKey -> E2eRecipients.trusts(trusted, from, fromKey) }
    }

    private companion object {
        const val QUEUE_CAPACITY = 64
        const val FEATURE_COMMAND = "command"
        const val FEATURE_SEALED = "sealed"

        fun carries(welcome: DeviceExchangeWelcome): Boolean =
            FEATURE_COMMAND in welcome.features && FEATURE_SEALED in welcome.features
    }
}
