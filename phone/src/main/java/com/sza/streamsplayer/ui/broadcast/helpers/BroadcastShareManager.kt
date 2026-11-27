package com.sza.streamsplayer.ui.broadcast.helpers

import com.sza.streamsplayer.broadcast.BroadcastState
import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorDto
import com.sza.streamsplayer.data.broadcast.auth.BroadcastCredentialRegistry
import com.sza.streamsplayer.data.exchange.publish.BroadcastExchangePublisher
import com.sza.streamsplayer.domain.usecase.broadcast.EncodeBroadcastDescriptorUseCase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import javax.inject.Inject

/**
 * S3172: every channel shares the descriptor the live session carries. Taking url, title and mode
 * apart here dropped the endpoint list, the live markers and the source id on the wire.
 */
class BroadcastShareManager @Inject constructor(
    private val encodeUseCase: EncodeBroadcastDescriptorUseCase,
    private val exchangePublisher: BroadcastExchangePublisher,
    private val credentials: BroadcastCredentialRegistry,
) {
    /** Emits whenever the shared descriptor or link password may have changed, so the panel redraws. */
    val shareChanges: Flow<Unit>
        get() = combine(exchangePublisher.published, credentials.revision) { _, _ -> }

    fun shareDescriptor(live: BroadcastState.Live): BroadcastDescriptorDto {
        val published = exchangePublisher.published.value ?: return live.descriptor
        return exchangePublisher.outwardDescriptor(live.descriptor.copy(endpoints = published.endpoints))
    }

    /**
     * S0032 item DK, LIVE-BROADCAST item P: what this phone hands its own watch - the published endpoints with the own
     * group key on `RELAY` and the tunnel pin on `TUNNEL`, so the watch plays the sealed routes, never a clear one.
     */
    fun ownDeviceDescriptor(live: BroadcastState.Live): BroadcastDescriptorDto {
        val published = exchangePublisher.published.value ?: return live.descriptor
        return exchangePublisher.ownDeviceDescriptor(live.descriptor.copy(endpoints = published.endpoints))
    }

    fun isAnnounced(live: BroadcastState.Live): Boolean = exchangePublisher.published.value != null

    /**
     * The outward link's password while the broadcast is announced and protected, null for an open link or a
     * LAN-only broadcast.
     */
    fun linkPassword(live: BroadcastState.Live): String? =
        credentials.linkPair?.password?.takeIf { isAnnounced(live) && shareDescriptor(live).isProtected }

    fun generateQrPayload(live: BroadcastState.Live): String = encodeUseCase.compress(shareDescriptor(live))

    fun generateJsonPayload(live: BroadcastState.Live): String = encodeUseCase.serializeJson(shareDescriptor(live))

    fun generateShareLink(live: BroadcastState.Live): String =
        BroadcastShareLinkFactory.create(generateQrPayload(live))
}
