package com.sza.streamsplayer.domain.exchange

import com.sza.streamsplayer.core.di.ApplicationScope
import com.sza.streamsplayer.data.exchange.DeviceExchangeEnvelope
import com.sza.streamsplayer.data.exchange.directory.ExchangeBroadcastOpener
import com.sza.streamsplayer.data.exchange.directory.ExchangeE2eTrust
import com.sza.streamsplayer.data.exchange.session.DeviceExchangeControlStream
import com.sza.streamsplayer.data.exchange.session.DeviceExchangeE2eKeyStore
import com.sza.streamsplayer.data.exchange.session.DeviceExchangeWelcome
import com.sza.streamsplayer.data.security.e2e.E2eRecipients
import com.sza.streamsplayer.data.security.e2e.E2eSelf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The target half of REMOTE-CONTROL on the wire (DEVICE-EXCHANGE 1.18 item GC), in this product's shape: the phone
 * holds one control stream per exchange entry (item BM), so requests arrive through that stream's listener alone.
 * Each is copied at once into its own queue, so a consent prompt holding one request for a minute never blocks the
 * stream's reader. The queue is worked in arrival order and every answer goes back on the control stream, only
 * while that stream's `welcome` lists `command` with `sealed`. Ported in shape from FastMediaSorter's
 * `RemoteCommandCoordinator`, whose outgoing tunnel and receive-only streams this product does not have.
 */
@Singleton
class RemoteCommandCoordinator @Inject constructor(
    private val stream: DeviceExchangeControlStream,
    private val keys: DeviceExchangeE2eKeyStore,
    private val trust: ExchangeE2eTrust,
    private val answers: RemoteCommandAnswerManager,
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
    }

    private suspend fun serve(envelope: DeviceExchangeEnvelope) {
        Timber.d("STRMOB-0168: command-request taken, stream carries command=%b", carriesCommands)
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
