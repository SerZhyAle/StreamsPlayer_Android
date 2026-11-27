package com.sza.streamsplayer.wear.service.helpers

import android.content.Context
import com.google.gson.JsonObject
import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorDto
import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorParser
import com.sza.streamsplayer.data.exchange.BroadcastDescriptorOrigin
import com.sza.streamsplayer.data.exchange.DeviceExchangeEnvelope
import com.sza.streamsplayer.data.exchange.EntryStore
import com.sza.streamsplayer.data.exchange.directory.SealedDirectoryOpener
import com.sza.streamsplayer.data.exchange.session.DeviceExchangeControlStream
import com.sza.streamsplayer.wear.R
import com.sza.streamsplayer.wear.data.exchange.WearBroadcastPlaybackResolver
import com.sza.streamsplayer.wear.di.ApplicationScope
import com.sza.streamsplayer.wear.domain.exchange.WearExchangeCastAction
import com.sza.streamsplayer.wear.domain.exchange.WearExchangeCastMachine
import com.sza.streamsplayer.wear.domain.exchange.WearExchangeCastOffer
import com.sza.streamsplayer.wear.domain.playback.WearBackgroundSession
import com.sza.streamsplayer.wear.domain.playback.WearBackgroundSessionState
import com.sza.streamsplayer.wear.service.WearPlaybackService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import java.io.Closeable
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The watch's receiver half of cast (contract DEVICE-EXCHANGE 7.8): reads `cast-offer` and `cast-stop` off the
 * control stream, lets [WearExchangeCastMachine] decide, and acts - answers on the control stream, asks through
 * [WearExchangeCastNotifier], plays the `RELAY` endpoint through a loopback proxy in the playback service. Every
 * machine call holds [mutex], because offers arrive on the stream reader and answers on the notification receiver.
 *
 * S0098: ported onto `exchange-core` (owner's answer of 2026-11-14, Q1). The donor's control streams, connector and
 * loopback bridge are the shared [DeviceExchangeControlStream], [SealedDirectoryOpener] for the offer's sealed box
 * (27 item DK) and [WearBroadcastPlaybackResolver], whose resolver opens the same relay proxies the phone plays
 * through. The watch holds one exchange entry, so an offer's [WearExchangeCastOffer.identity] is its caster's device.
 */
@Singleton
class WearExchangeCastCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val control: DeviceExchangeControlStream,
    private val entries: EntryStore,
    private val sealedOpener: SealedDirectoryOpener,
    private val resolver: WearBroadcastPlaybackResolver,
    private val notifier: WearExchangeCastNotifier,
    private val serviceStarter: WearCastServiceStarter,
    private val playbackSession: WearBackgroundSessionState,
    @ApplicationScope private val scope: CoroutineScope,
) : DeviceExchangeControlStream.Listener {

    private val mutex = Mutex()
    private val machine = WearExchangeCastMachine()
    private val parser = BroadcastDescriptorParser()
    private val envelopes = Channel<DeviceExchangeEnvelope>(Channel.UNLIMITED)
    private val endpoints = mutableMapOf<String, BroadcastDescriptorDto>()
    private val expiries = mutableMapOf<String, Job>()
    private var current: Playing? = null

    private val mutablePlaying = MutableStateFlow(false)

    /** True while a cast this watch accepted is playing; the control stream stays up for its `cast-stop`. */
    val playing: StateFlow<Boolean> = mutablePlaying.asStateFlow()

    /** S4339 test seam: the endpoints retained right now, the count the ownership tests bring back to zero. */
    internal val retainedEndpointCount: Int get() = endpoints.size

    suspend fun follow() {
        control.addListener(this)
        try {
            coroutineScope {
                launch { for (envelope in envelopes) mutex.withLock { onControlEnvelope(envelope) } }
                launch { playbackSession.session.collect { session -> mutex.withLock { onPlaybackSession(session) } } }
            }
        } finally {
            control.removeListener(this)
        }
    }

    /** Called on the control stream's reader task; the work is handed to [follow]'s collector. */
    override fun onEnvelope(envelope: DeviceExchangeEnvelope) {
        if (envelope.type in CAST_TYPES) envelopes.trySend(envelope)
    }

    /** The owner's Listen or Decline from the notification. */
    fun onUserAnswer(broadcastId: String, accepted: Boolean) {
        scope.launch { mutex.withLock { perform(machine.onUserAnswer(broadcastId, accepted)) } }
    }

    private suspend fun onControlEnvelope(envelope: DeviceExchangeEnvelope) {
        when (envelope.type) {
            DeviceExchangeEnvelope.TYPE_CAST_OFFER -> onOffer(envelope)
            DeviceExchangeEnvelope.TYPE_CAST_STOP, DeviceExchangeEnvelope.TYPE_BROADCAST_END ->
                envelope.string(KEY_BROADCAST_ID)?.let { perform(machine.onStopped(it)) }
        }
    }

    private suspend fun onOffer(envelope: DeviceExchangeEnvelope) {
        val broadcast = envelope.obj(KEY_BROADCAST)
        val broadcastId = broadcast?.get(KEY_BROADCAST_ID)?.takeIf { it.isJsonPrimitive }?.asString
            ?: envelope.string(KEY_BROADCAST_ID)
        if (broadcastId.isNullOrBlank()) {
            Timber.w("WearExchangeCastCoordinator: a cast offer named no broadcast")
            return
        }
        val descriptor = broadcast?.let { relayDescriptor(broadcastId, it) }
        descriptor?.let { endpoints[broadcastId] = it }
        val title = descriptor?.title ?: broadcast?.get(KEY_TITLE)?.takeIf { it.isJsonPrimitive }?.asString
        val offer = WearExchangeCastOffer(envelope.string(KEY_FROM_DEVICE_ID).orEmpty(), broadcastId, title)
        perform(machine.onOffer(offer, playable = descriptor != null, playAtOnce = false))
    }

    // LIVE-BROADCAST amendment 15: a cast to the watch plays AUDIO_ONLY over RELAY; a cast carries no access secret,
    // so a protected descriptor is not playable here. 27 item DK: the box opens with the keys the watch already
    // trusts; a box that does not open leaves the sealed relay keyless, and the resolver then finds no route.
    private suspend fun relayDescriptor(broadcastId: String, broadcast: JsonObject): BroadcastDescriptorDto? {
        val delivered = broadcast.get(KEY_DESCRIPTOR)?.takeIf { it.isJsonObject }?.toString() ?: return null
        val sealed = broadcast.get(KEY_SEALED)?.takeIf { it.isJsonObject }?.toString()
        val opened = openSealed(broadcastId, delivered, sealed)
        val dto = parser.parse(opened)?.takeIf { it.mode == MODE_AUDIO_ONLY && it.auth == null } ?: return null
        val relay = dto.getEffectiveEndpoints().filter {
            it.transport.equals(TRANSPORT_RELAY, ignoreCase = true) && it.mode.equals(MODE_AUDIO_ONLY, ignoreCase = true)
        }
        return if (relay.isEmpty()) null else dto.copy(endpoints = relay)
    }

    private suspend fun openSealed(broadcastId: String, descriptor: String, sealed: String?): String {
        if (sealed == null) return descriptor
        val own = runCatching { entries.getEntry()?.deviceId }.getOrNull() ?: return descriptor
        return try {
            sealedOpener.openCast(own, broadcastId, descriptor, sealed)
        } catch (e: IOException) {
            Timber.w(e, "WearExchangeCastCoordinator: the offer's sealed box did not open")
            descriptor
        }
    }

    // The service reports what it plays; once it stopped playing this cast - the owner's stop, the stream's end -
    // the cast is over here too, and the proxy it kept up is released.
    private suspend fun onPlaybackSession(session: WearBackgroundSession?) {
        val playing = current ?: return
        if (session?.mediaUri == playing.url) {
            playing.seen = true
        } else if (playing.seen) {
            perform(machine.onStopped(playing.broadcastId))
        }
    }

    private suspend fun perform(actions: List<WearExchangeCastAction>) {
        actions.forEach { action ->
            when (action) {
                is WearExchangeCastAction.Answer -> answer(action)
                is WearExchangeCastAction.Ask -> ask(action.offer)
                is WearExchangeCastAction.Play -> play(action.offer)
                is WearExchangeCastAction.Dismiss -> dismiss(action)
                is WearExchangeCastAction.StopPlaying -> stopPlaying(action.broadcastId)
            }
        }
    }

    private suspend fun answer(action: WearExchangeCastAction.Answer) {
        val envelope = DeviceExchangeEnvelope.of(DeviceExchangeEnvelope.TYPE_CAST_ANSWER) {
            addProperty(KEY_BROADCAST_ID, action.offer.broadcastId)
            addProperty(KEY_ACCEPTED, action.accepted)
            action.reason?.let { addProperty(DeviceExchangeEnvelope.KEY_REASON, it) }
        }
        if (!control.post(envelope)) {
            Timber.i("WearExchangeCastCoordinator: the answer found no live stream; the server answers timeout")
        }
        if (!action.accepted) endpoints.remove(action.offer.broadcastId)
    }

    private suspend fun ask(offer: WearExchangeCastOffer) {
        val id = offer.broadcastId
        if (notifier.ask(id, offer.title)) {
            expiries.remove(id)?.cancel()
            expiries[id] = scope.launch {
                delay(WearExchangeCastNotifier.ANSWER_WINDOW_MS)
                mutex.withLock { perform(machine.onExpired(id)) }
            }
        } else {
            Timber.i("WearExchangeCastCoordinator: notifications are off, the offer is declined")
            perform(machine.onUserAnswer(id, accepted = false))
        }
    }

    // S4339: the question's dismissal releases the offer's endpoint unless the machine says the accepted answer's
    // Play is still to come - that ordering is the one dismiss the endpoint must survive.
    private fun dismiss(action: WearExchangeCastAction.Dismiss) {
        expiries.remove(action.broadcastId)?.cancel()
        notifier.cancel()
        if (!action.keepsEndpoint) endpoints.remove(action.broadcastId)
    }

    private suspend fun play(offer: WearExchangeCastOffer) {
        val descriptor = endpoints[offer.broadcastId] ?: return
        current?.let { stopPlaying(it.broadcastId) }
        val resolved = try {
            resolver.resolve(descriptor, origin = BroadcastDescriptorOrigin.CAST)
        } catch (e: IOException) {
            Timber.w(e, "WearExchangeCastCoordinator: the relay proxy did not open")
            null
        }
        if (resolved == null) {
            // S4339: nothing started, so nothing is kept - the offer leaves the machine and its endpoint too.
            perform(machine.onStopped(offer.broadcastId))
            endpoints.remove(offer.broadcastId)
            return
        }
        current = Playing(offer.broadcastId, resolved.playUrl, resolved.closeableProxy)
        mutablePlaying.value = true
        if (!serviceStarter.start(resolved.playUrl, offer.title ?: context.getString(R.string.wear_exchange_cast_title))) {
            perform(machine.onStopped(offer.broadcastId))
        }
    }

    private fun stopPlaying(broadcastId: String) {
        val playing = current?.takeIf { it.broadcastId == broadcastId } ?: return
        current = null
        mutablePlaying.value = false
        endpoints.remove(broadcastId)
        runCatching { playing.proxy?.close() }
            .onFailure { Timber.w(it, "WearExchangeCastCoordinator: the relay proxy did not close") }
        if (playbackSession.session.value?.mediaUri == playing.url) {
            try {
                context.startService(WearPlaybackService.stopIntent(context))
            } catch (e: IllegalStateException) {
                Timber.w(e, "WearExchangeCastCoordinator: the playback service could not be told to stop")
            }
        }
    }

    private class Playing(val broadcastId: String, val url: String, val proxy: Closeable?) {
        var seen = false
    }

    private companion object {
        const val TRANSPORT_RELAY = "RELAY"
        const val MODE_AUDIO_ONLY = "AUDIO_ONLY"
        const val KEY_BROADCAST = "broadcast"
        const val KEY_BROADCAST_ID = "broadcastId"
        const val KEY_DESCRIPTOR = "descriptor"
        const val KEY_SEALED = "sealed"
        const val KEY_TITLE = "title"
        const val KEY_FROM_DEVICE_ID = "fromDeviceId"
        const val KEY_ACCEPTED = "accepted"
        val CAST_TYPES = setOf(
            DeviceExchangeEnvelope.TYPE_CAST_OFFER,
            DeviceExchangeEnvelope.TYPE_CAST_STOP,
            DeviceExchangeEnvelope.TYPE_BROADCAST_END,
        )
    }
}
