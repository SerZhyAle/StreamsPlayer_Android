package com.sza.streamsplayer.wear.data.wear
import com.google.android.gms.wearable.*
import com.google.gson.Gson
import com.sza.streamsplayer.wear.data.repository.WearPhonePinsRepository
import com.sza.streamsplayer.wear.di.ApplicationScope
import com.sza.streamsplayer.wear.domain.model.*
import com.sza.streamsplayer.wear.domain.usecase.StoreTransferredStreamUseCase
import com.sza.streamsplayer.wear.domain.usecase.SendStreamPinsDeltaUseCase
import com.sza.streamsplayer.wear.util.errorUnlessCancellation
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import timber.log.Timber
import javax.inject.Inject
@AndroidEntryPoint
class WatchWearListenerService : WearableListenerService() {
    private val envelopeCodec = WearEventEnvelopeCodec()
    @Inject lateinit var coordinator: com.sza.streamsplayer.wear.data.wear.helpers.WearTransferOutcomeCoordinator
    @Inject lateinit var gson: Gson
    @Inject lateinit var exchangeHandover: WearExchangeHandoverReceiver
    @Inject lateinit var exchangeLeave: WearExchangeLeaveReceiver
    @Inject lateinit var broadcastHandoff: WearBroadcastHandoffReceiver
    @Inject lateinit var wearPhonePinsRepository: WearPhonePinsRepository
    @Inject lateinit var storeTransferredStreamUseCase: StoreTransferredStreamUseCase
    @Inject lateinit var sendPins: SendStreamPinsDeltaUseCase
    @Inject @ApplicationScope lateinit var applicationScope: CoroutineScope
    // S0129 (S2551): the camera-viewing half, which runs the other way - this watch asks and the phone answers.
    @Inject lateinit var cameraPayloadCodec: CameraSessionPayloadCodec
    @Inject lateinit var phoneCameraSessionHolder: com.sza.streamsplayer.wear.domain.repository.PhoneCameraSessionHolder
    // S0130 (S2550): the listening half. The notifier is the ONLY one of these the start path touches -
    // the microphone is opened from the window the owner's tap opens, never from here (ADR-6).
    @Inject lateinit var listenRequestNotifier: com.sza.streamsplayer.wear.service.helpers.ListenRequestNotifier
    @Inject lateinit var listenRequestRegistry: com.sza.streamsplayer.wear.domain.listen.ListenRequestRegistry
    @Inject lateinit var listenAckSender: ListenAckSender
    @Inject lateinit var listenSessionTerminator: com.sza.streamsplayer.wear.service.helpers.ListenSessionTerminator
    @Inject lateinit var listenSessionStateHolder: com.sza.streamsplayer.wear.domain.listen.ListenSessionStateHolder
    @Inject lateinit var listenPayloadCodec: ListenSessionPayloadCodec
    override fun onDataChanged(events: DataEventBuffer) {
        for (event in events) {
            if (event.type != DataEvent.TYPE_CHANGED || event.dataItem.uri.path != WearDataLayerPaths.STREAM_PINS) continue
            val bytes = DataMapItem.fromDataItem(event.dataItem).dataMap.getByteArray("payload") ?: continue
            handleStreamPinsPush(bytes)
        }
    }
    override fun onCapabilityChanged(info: CapabilityInfo) {
        applicationScope.launch { sendPins() }
    }
    override fun onMessageReceived(event: MessageEvent) {
        when (event.path) {
            WearDataLayerPaths.STREAM_BROADCAST_PASS -> applicationScope.launch {
                try {
                    val envelope = envelopeCodec.decode(event.data)
                    val payload = gson.fromJson(envelope.data.decodeToString(), WearBroadcastHandoffPayload::class.java)
                    sendStreamTransferAck(event.sourceNodeId, broadcastHandoff.take(payload))
                } catch (e: Exception) { e.errorUnlessCancellation("Watch broadcast hand-off failed") }
            }
            WearDataLayerPaths.EXCHANGE_LEAVE -> applicationScope.launch {
                try { exchangeLeave.handle(event.sourceNodeId, event.data) }
                catch (e: Exception) { e.errorUnlessCancellation("Watch exchange removal failed") }
            }
            WearDataLayerPaths.EXCHANGE_HANDOVER -> applicationScope.launch {
                try { exchangeHandover.handle(event.sourceNodeId, event.data) }
                catch (e: Exception) { e.errorUnlessCancellation("Watch exchange hand-over failed") }
            }
            WearDataLayerPaths.PLAYBACK_CMD -> handlePlaybackCommand(event.data)
            WearDataLayerPaths.CAMERA_VIEW_ACK -> handleCameraViewAck(event.data)
            WearDataLayerPaths.LISTEN_START -> handleListenStart(event.sourceNodeId, event.data)
            WearDataLayerPaths.LISTEN_STOP -> handleListenStop(event.sourceNodeId, event.data)
            WearDataLayerPaths.STREAM_TRANSFER -> applicationScope.launch {
                try {
                    val envelope = envelopeCodec.decode(event.data)
                    val payload = gson.fromJson(envelope.data.decodeToString(), WearStreamTransferPayload::class.java)
                    val result = storeTransferredStreamUseCase(payload)
                    val ack = if (payload.openNow && result.channel != null) coordinator.streamAck(result.channel, payload.requestId) else result.ack
                    sendStreamTransferAck(event.sourceNodeId, ack)
                } catch (e: Exception) { e.errorUnlessCancellation("Stream transfer failed") }
            }
        }
    }
    private fun handleStreamPinsPush(payloadBytes: ByteArray) {
        applicationScope.launch {
            try {
                val envelope = envelopeCodec.decode(payloadBytes)
                val payload = gson.fromJson(envelope.data.decodeToString(), WearStreamPinsPayload::class.java)
                wearPhonePinsRepository.replaceAll(payload.identities)
            } catch (e: CancellationException) {
                // The service scope was torn down; swallowing this would leave the coroutine machinery
                // believing the job is still live (S1363/S1889/S1910).
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Failed to apply stream pins push - keeping the previously stored set")
            }
        }
    }
    private fun handlePlaybackCommand(data: ByteArray) {
        applicationScope.launch {
            try {
                val envelope = envelopeCodec.decode(data)
                val commandName = gson.fromJson(envelope.data.decodeToString(), String::class.java)
                val command = WearPlaybackCommand.valueOf(commandName)
                WatchPlaybackCommandEvents.commandFlow.emit(command)
            } catch (e: Exception) {
                e.errorUnlessCancellation("Failed to deserialize playback command")
            }
        }
    }
    /**
     * S2551: the phone's answer to a camera command, carried from the donor listener (S0129).
     *
     * An undecodable payload and an ack naming another request are dropped rather than acted on. The id of the LIVE
     * session is matched too (S3223): it is the id the phone names when it announces the end of a session nobody here
     * asked to end.
     */
    private fun handleCameraViewAck(data: ByteArray) {
        val ack = cameraPayloadCodec.decodeAck(data)
        val awaited = phoneCameraSessionHolder.awaitingRequestId
        val live = phoneCameraSessionHolder.liveRequestId
        Timber.d("S0129: camera ack refusal=%s served=%s", ack?.refusal, ack?.url?.isNotBlank())
        when {
            ack == null -> Timber.w("Dropped an undecodable camera ack")

            ack.requestId != awaited && ack.requestId != live ->
                Timber.w("Dropped a camera ack for %s while awaiting %s", ack.requestId, awaited)

            ack.refusal != null -> phoneCameraSessionHolder.markRefused(
                ack.refusal.asSessionFailure(unrequested = ack.requestId != awaited)
            )

            else -> phoneCameraSessionHolder.markLive(
                PhoneCameraSessionState.Live(
                    requestId = ack.requestId,
                    url = ack.url,
                    lenses = ack.lenses,
                    activeLensId = ack.activeLensId
                )
            )
        }
    }
    /**
     * S2550 ADR-6: the whole watch-side start path, and it deliberately starts nothing. It raises the
     * request and returns; the microphone is opened from the window the owner's tap opens, and from
     * nowhere else. The two answers it does send are the two the owner never sees: a watch with
     * notifications off was never asked, and an unanswered request that timed out has expired.
     */
    private fun handleListenStart(nodeId: String, data: ByteArray) {
        val command = listenPayloadCodec.decodeCommand(data) ?: return
        Timber.d("S0130: listen start received")
        if (isListenSessionTaken()) {
            // Refused rather than queued, and answered without touching the registry: the phone that
            // is already waiting must keep its claim on the one answer this watch has to give.
            listenAckSender.answerRefusalTo(nodeId, command.requestId, ListenRefusal.BUSY)
            return
        }
        listenRequestRegistry.remember(
            com.sza.streamsplayer.wear.domain.listen.ListenRequester(nodeId, command.requestId)
        )
        val posted = listenRequestNotifier.notifyListenRequest {
            listenAckSender.answerRefusal(ListenRefusal.EXPIRED)
        }
        if (!posted) {
            listenAckSender.answerRefusal(ListenRefusal.NOT_ASKED)
        }
    }

    /** True while this watch owes an answer to somebody, or is already serving one. */
    private fun isListenSessionTaken(): Boolean =
        listenRequestNotifier.hasPendingRequest || listenSessionStateHolder.state.value.isActive

    /**
     * The stop half. Idempotent by construction: a stop with nothing running still answers. The
     * requester is remembered again, because a stop may arrive from a phone that reconnected under a
     * new node id since it asked to listen.
     */
    private fun handleListenStop(nodeId: String, data: ByteArray) {
        val command = listenPayloadCodec.decodeCommand(data) ?: return
        listenRequestRegistry.remember(
            com.sza.streamsplayer.wear.domain.listen.ListenRequester(nodeId, command.requestId)
        )
        listenSessionTerminator.end()
        listenAckSender.answerRefusal(ListenRefusal.STOPPED)
    }

    private suspend fun sendStreamTransferAck(nodeId: String, ack: WearStreamTransferAck) {
        if (nodeId.isBlank()) return
        try {
            Wearable.getMessageClient(this)
                .sendMessage(
                    nodeId,
                    WearDataLayerPaths.STREAM_TRANSFER_ACK,
                    gson.toJson(ack).toByteArray(Charsets.UTF_8)
                )
                .await()
        } catch (e: Exception) {
            e.errorUnlessCancellation("Failed to send stream transfer ack")
        }
    }
}
object WatchPlaybackCommandEvents {
    val commandFlow = MutableSharedFlow<WearPlaybackCommand>(extraBufferCapacity = 4)
}

object WatchStreamOpenEvents {
    val requestFlow = MutableSharedFlow<WearStreamChannel>(extraBufferCapacity = 1)
    val openedFlow = MutableSharedFlow<String>(extraBufferCapacity = 1)
}
