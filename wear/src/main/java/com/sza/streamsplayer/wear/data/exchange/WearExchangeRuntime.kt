package com.sza.streamsplayer.wear.data.exchange

import com.google.gson.Gson
import com.sza.streamsplayer.broadcast.BroadcastMode
import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorDto
import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorSerializer
import com.sza.streamsplayer.data.broadcast.BroadcastEndpointDto
import com.sza.streamsplayer.data.broadcast.auth.BroadcastCredentialRegistry
import com.sza.streamsplayer.data.broadcast.auth.BroadcastLinkChoice
import com.sza.streamsplayer.data.exchange.ExchangeAccountEntry
import com.sza.streamsplayer.data.exchange.ExchangeAccountState
import com.sza.streamsplayer.data.exchange.publish.BroadcastExchangePublisher
import com.sza.streamsplayer.data.exchange.session.DeviceExchangeAccountClient
import com.sza.streamsplayer.data.exchange.session.DeviceExchangeControlStream
import com.sza.streamsplayer.wear.di.ApplicationScope
import com.sza.streamsplayer.wear.domain.broadcast.WearBroadcastSessionState
import com.sza.streamsplayer.wear.domain.broadcast.WearBroadcastSessionStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/** The donor watch runtime wired to the shared client; the screen policy holds the stream outside a live broadcast. */
@Singleton
class WearExchangeRuntime @Inject constructor(
    private val store: WearExchangeEntryStore,
    private val control: DeviceExchangeControlStream,
    private val publisher: BroadcastExchangePublisher,
    private val broadcast: WearBroadcastSessionStateHolder,
    val presence: WearExchangePresence,
    private val network: com.sza.streamsplayer.wear.domain.repository.WearNetworkChannelMonitor,
    private val cast: com.sza.streamsplayer.wear.service.helpers.WearExchangeCastCoordinator,
    private val credentials: BroadcastCredentialRegistry,
    private val descriptorSerializer: BroadcastDescriptorSerializer,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val started = AtomicBoolean(false)
    val publishState = publisher.state
    val published = publisher.published
    val linkPassword: StateFlow<String?> = credentials.revision
        .map { credentials.linkPair?.password }
        .stateIn(scope, SharingStarted.Eagerly, credentials.linkPair?.password)

    fun qrPayload(live: WearBroadcastSessionState.Live): String {
        val currentPublished = publisher.published.value ?: return live.descriptorQrPayload
        val descriptor = Gson().fromJson(live.descriptorJson, BroadcastDescriptorDto::class.java)
        val outward = publisher.outwardDescriptor(descriptor.copy(endpoints = currentPublished.endpoints))
        return descriptorSerializer.serializeCompressed(outward)
    }

    /** DEVICE-EXCHANGE 1.6 item DS: the watch's one entry is its outgoing entry while it is connected and may produce. */
    suspend fun hasOutgoingEntry(): Boolean = store.getAccountEntry()?.let(::mayProduce) == true

    /**
     * The wearer's stop of a live broadcast is a deliberate end (LIVE-BROADCAST item T, DEVICE-EXCHANGE item DX): the
     * service calls this before it stops the LAN server, so `broadcast-end` and the relay upload's clean end go out
     * while the stream is still served. Bounded, and nothing is waited for without a control stream; the holders let go
     * when the session state leaves `Live` below. True when `broadcast-end` was written.
     */
    suspend fun endBroadcastDeliberately(): Boolean = publisher.announceDeliberateEnd()

    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            store.entries.collect { entry -> control.setEntry(entry?.takeIf {
                it.state == ExchangeAccountState.Connected
            }?.toDeviceExchangeAccountEntry()) }
        }
        // S0038: the account directory is read by the shared AccountBroadcastDirectory while the Own list holds it.
        scope.launch { presence.connection.collect { control.updateActivityForeground(it) } }
        scope.launch {
            control.signInReason.collect { reason ->
                when (reason) {
                    in DeviceExchangeAccountClient.AUTHENTICATION_REASONS -> store.updateState(ExchangeAccountState.NeedsSignIn)
                    "certificate-changed", "certificate-untrusted" -> store.updateState(ExchangeAccountState.CertificateChanged)
                }
            }
        }
        // Items DT and BM: every live broadcast is announced from its start, with no switch, and the control stream is
        // held for as long as it is served - whichever screen is in front.
        scope.launch {
            combine(broadcast.state, store.entries, network.channel) { live, entry, channel ->
                val ownNetwork = channel.kind in setOf(com.sza.streamsplayer.wear.domain.model.WearNetworkChannelKind.WIFI,
                    com.sza.streamsplayer.wear.domain.model.WearNetworkChannelKind.CELLULAR)
                Publication(live as? WearBroadcastSessionState.Live, entry, ownNetwork)
            }.distinctUntilChanged().collectLatest { next ->
                publisher.endAndAwait()
                val live = next.live ?: return@collectLatest
                val entry = next.entry?.takeIf { next.ownNetwork && mayProduce(it) } ?: return@collectLatest
                Timber.d("S0069: watch broadcast announced on the outgoing entry without a switch")
                val descriptor = Gson().fromJson(live.descriptorJson, BroadcastDescriptorDto::class.java)
                publisher.startAndAwait(BroadcastExchangePublisher.Session(
                    mode = BroadcastMode.AUDIO_ONLY, title = descriptor.title ?: entry.deviceName,
                    sourceId = descriptor.sourceId, maxListeners = 4,
                    localPort = live.endpoint.port, localPath = "/listen", localHost = live.endpoint.host,
                    lanEndpoint = { if (java.net.InetAddress.getByName(live.endpoint.host).isLoopbackAddress) null else
                        BroadcastEndpointDto(live.endpoint.url, "HTTP", "AUDIO_ONLY", audioCodec = "aac",
                            isLive = true, targetLatencyMs = 200L) },
                    tunnelPort = { if (it == "http") live.endpoint.port else null },
                    holdPresence = true, relaySourceUrl = live.endpoint.url,
                    minimumServerListeners = 1, lanListeners = { broadcast.lanListeners.value },
                    linkChoice = BroadcastLinkChoice.Generated,
                ))
            }
        }
        scope.launch { broadcast.lanListeners.collect { publisher.updateLanListeners(it) } }
        // S0098, DEVICE-EXCHANGE 7.8: offers are heard while the stream is held; an accepted cast holds it for its
        // `cast-stop`, as the donor's presence policy does with the coordinator's playing flag.
        scope.launch { cast.follow() }
        scope.launch { cast.playing.collect { control.updatePlaybackActive(it) } }
    }

    private fun mayProduce(entry: ExchangeAccountEntry) = entry.state == ExchangeAccountState.Connected && !entry.isGuest

    private data class Publication(val live: WearBroadcastSessionState.Live?, val entry: ExchangeAccountEntry?,
        val ownNetwork: Boolean)
}
