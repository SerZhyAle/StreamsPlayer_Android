package com.sza.streamsplayer.domain.usecase

import com.google.gson.Gson
import com.sza.streamsplayer.core.util.warnUnlessCancellation
import com.sza.streamsplayer.domain.model.WearEventEnvelope
import com.sza.streamsplayer.domain.model.WearEventEnvelopeCodec
import com.sza.streamsplayer.domain.model.WearStreamTransferAck
import com.sza.streamsplayer.domain.model.WearStreamTransferPayload
import com.sza.streamsplayer.domain.repository.WearableDataLayerRepository
import com.sza.streamsplayer.service.WearDataLayerPaths
import com.sza.streamsplayer.service.WearSyncEvents
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import javax.inject.Inject

/**
 * S1799: sends one stream description to the watch and resolves the correlated outcome the streams
 * screen shows the user. "No watch", "watch silent" and "watch refused" are distinct answers -
 * criterion 4 of the spec is that the phone never reports success it cannot prove.
 */
class SendStreamToWatchUseCase @Inject constructor(
    private val wearableRepository: WearableDataLayerRepository,
    private val gson: Gson,
    private val descriptors: com.sza.streamsplayer.data.broadcast.BroadcastDescriptorStore? = null,
    // S0098: where the pass of a protected broadcast comes from - the own devices' pair of the live broadcast,
    // or the pair the person typed for a stored channel (LIVE-BROADCAST item P).
    private val credentialRegistry: com.sza.streamsplayer.data.broadcast.auth.BroadcastCredentialRegistry? = null,
    private val passwords: com.sza.streamsplayer.domain.repository.BroadcastPasswordStore? = null,
    private val streams: com.sza.streamsplayer.data.repository.StreamSourceRepository? = null,
) {

    private val envelopeCodec = WearEventEnvelopeCodec()

    sealed interface Outcome {
        data class Delivered(val updated: Boolean) : Outcome
        data object WatchUnavailable : Outcome
        data object NoReply : Outcome
        data class Error(val message: String?) : Outcome

        /** S1944: stored and playing - the watch app was on screen and navigated to its player. */
        data object Opened : Outcome

        /**
         * S1944: stored, but not opened, because the watch app was not on screen. Kept apart from
         * [Error] deliberately: the platform forbids waking the watch app from a Data Layer message
         * (ADR-1), so this is the ordinary ending of a normal request, and the user is told what to
         * do rather than that something broke.
         */
        data object WatchAppNotOpen : Outcome

        /** S4261: the watch has no endpoint of the broadcast it plays, or it is protected without its pass. */
        data object Unplayable : Outcome

        /** S4261: silence to the descriptor form, which a watch build older than the form never answers. */
        data object NoReplyToBroadcast : Outcome
    }

    // Test seam: production keeps the default; unit tests shrink it so NoReply cases finish fast.
    internal var ackTimeoutMs: Long = ACK_TIMEOUT_MS

    suspend operator fun invoke(
        title: String,
        url: String,
        mediaKind: String,
        openNow: Boolean = false,
        // S0098: the phone's own live broadcast; its descriptor travels when it has `auth` or a server endpoint.
        live: com.sza.streamsplayer.data.broadcast.BroadcastDescriptorDto? = null,
    ): Outcome {
        val nodes = wearableRepository.getConnectedNodes()
        if (nodes.isEmpty()) return Outcome.WatchUnavailable

        val requestId = UUID.randomUUID().toString()
        val registry = credentialRegistry
        val own = if (live != null && registry != null && registry.isProtected) registry.ownPair else null
        val found = descriptors?.getByUrl(url)
        val base = found ?: live?.takeIf { dto ->
            own != null || dto.auth != null || dto.getEffectiveEndpoints().any { it.transport.uppercase() in SERVER_TRANSPORTS }
        }
        // DEVICE-EXCHANGE item BF: `credentials` never leaves the phone in a descriptor; the pair goes as the pass.
        val descriptor = base?.let { dto ->
            dto.copy(
                credentials = null,
                auth = dto.auth ?: own?.let { com.sza.streamsplayer.data.broadcast.BroadcastAuthDto(user = it.user) },
            )
        }
        val pass = descriptor?.auth?.let { auth -> passFor(url, auth.user, own, base?.credentials) }
        // Item P: a protected broadcast whose password the phone does not hold is not handed off at all.
        if (descriptor?.auth != null && pass == null) return Outcome.Unplayable
        val payload = WearStreamTransferPayload(
            requestId = requestId,
            name = title,
            url = url,
            mediaKind = mediaKind,
            // S1944: the same transfer, asked to end in a player rather than in a list. The default
            // keeps every existing caller sending exactly what it sent before.
            openNow = openNow
        )
        val transferred = descriptor?.let { dto ->
            com.sza.streamsplayer.domain.model.WearBroadcastHandoffPayload(
                requestId = requestId, name = title, url = url, mediaKind = mediaKind, openNow = openNow,
                broadcastId = dto.getEffectiveEndpoints().firstNotNullOfOrNull { endpoint ->
                    val path = runCatching { java.net.URI(endpoint.url).rawPath }.getOrNull()
                    Regex("/v2/b/([^/]+)/stream").matchEntire(path.orEmpty())?.groupValues?.get(1)
                }.orEmpty(), descriptor = gson.toJsonTree(dto).asJsonObject, pass = pass,
            )
        }
        val path = if (transferred == null) WearDataLayerPaths.STREAM_TRANSFER else WearDataLayerPaths.STREAM_BROADCAST_PASS
        val envelope = WearEventEnvelope(
            eventType = WearDataLayerPaths.EVENT_STREAM_TRANSFER,
            sentAt = System.currentTimeMillis(),
            data = gson.toJson(transferred ?: payload).toByteArray(Charsets.UTF_8)
        )
        val bytes = envelopeCodec.encode(envelope)

        return coroutineScope {
            // UNDISPATCHED: the collector must be subscribed before the first send, or a fast ack
            // lands between send and subscribe and the transfer misreports as NoReply.
            val ack = async(start = CoroutineStart.UNDISPATCHED) {
                withTimeoutOrNull(ackTimeoutMs) {
                    WearSyncEvents.streamTransferAckFlow.first { it.requestId == requestId }
                }
            }
            val accepted = nodes.count { node ->
                runCatching {
                    wearableRepository.sendMessage(node.id, path, bytes)
                }.onFailure { it.warnUnlessCancellation("Failed to send stream transfer to node ${node.id}") }
                    .isSuccess
            }
            // A watch that left the Data Layer after getConnectedNodes() refuses every send; waiting out
            // the ack timeout would report that as NoReply 15 s later instead of WatchUnavailable now.
            if (accepted == 0) {
                ack.cancel()
                Outcome.WatchUnavailable
            } else {
                mapAck(ack.await(), transferred != null)
            }
        }
    }

    private fun mapAck(ack: WearStreamTransferAck?, isHandoff: Boolean): Outcome = when (ack?.outcome) {
        null -> if (isHandoff) Outcome.NoReplyToBroadcast else Outcome.NoReply
        WearStreamTransferAck.OUTCOME_UNPLAYABLE -> Outcome.Unplayable
        WearStreamTransferAck.OUTCOME_STORED -> Outcome.Delivered(updated = false)
        WearStreamTransferAck.OUTCOME_UPDATED -> Outcome.Delivered(updated = true)
        WearStreamTransferAck.OUTCOME_OPENED -> Outcome.Opened
        WearStreamTransferAck.OUTCOME_NOT_FOREGROUND -> Outcome.WatchAppNotOpen
        else -> Outcome.Error(ack.message)
    }

    private suspend fun passFor(
        url: String,
        user: String,
        own: com.sza.streamsplayer.data.broadcast.auth.BroadcastCredentialPair?,
        opened: com.sza.streamsplayer.data.broadcast.BroadcastCredentialsDto?,
    ): com.sza.streamsplayer.domain.model.WearBroadcastPass? {
        val password = own?.password ?: opened?.password
            ?: streams?.getByUrl(url)?.let { passwords?.get(it.id) }?.password
        return password?.let { com.sza.streamsplayer.domain.model.WearBroadcastPass(own?.user ?: opened?.user ?: user, it) }
    }

    companion object {
        private const val ACK_TIMEOUT_MS = 15_000L
        private val SERVER_TRANSPORTS = setOf("RELAY", "TUNNEL")
    }
}
