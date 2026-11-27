package com.sza.streamsplayer.domain.usecase.streams

import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorStore
import com.sza.streamsplayer.data.exchange.PinnedRelayStatusProbe
import com.sza.streamsplayer.data.exchange.RelayStatusProbe
import com.sza.streamsplayer.domain.model.BroadcastStartState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import javax.inject.Inject

/**
 * S4247, research item 3: asks the relay of a waiting row whether its broadcast has started. It probes only while
 * collected - the screen's lifecycle decides when - once per [PROBE_PERIOD_MS], well above the server's 10 unknown
 * ids per minute per address, and stops at the link's expiry.
 *
 * Here the expiry rides in the stored descriptor itself (LIVE-BROADCAST item S, STRMOB-0166), so the descriptor store
 * stands where FastMediaSorter keeps a pending store beside the row, and the relay is asked through the shared probe.
 */
class WatchBroadcastStartUseCase internal constructor(
    private val probe: RelayStatusProbe,
    private val descriptors: BroadcastDescriptorStore,
    private val nowMs: () -> Long,
    private val ioDispatcher: CoroutineDispatcher,
) {

    @Inject
    constructor(probe: PinnedRelayStatusProbe, descriptors: BroadcastDescriptorStore) :
        this(probe, descriptors, System::currentTimeMillis, Dispatchers.IO)

    /** [url] is the address the descriptor is stored under, its own top-level `url`. */
    operator fun invoke(url: String): Flow<BroadcastStartState> = flow {
        val stored = descriptors.getByUrl(url)
        val untilMs = stored?.pending?.untilMs()
        val relay = stored?.getEffectiveEndpoints()
            ?.firstOrNull { it.transport.equals(TRANSPORT_RELAY, ignoreCase = true) }
        var state: BroadcastStartState = BroadcastStartState.Expired
        if (untilMs != null && relay != null) state = BroadcastStartState.Waiting(untilMs)
        while (state is BroadcastStartState.Waiting) {
            state = when {
                nowMs() >= state.untilMs -> BroadcastStartState.Expired
                probe.status(requireNotNull(relay)) in ON_AIR_STATUSES -> BroadcastStartState.Started
                else -> state
            }
            emit(state)
            if (state is BroadcastStartState.Waiting) delay(PROBE_PERIOD_MS)
        }
        if (untilMs != null) descriptors.clearPending(url)
        if (untilMs == null || relay == null) emit(state)
    }.flowOn(ioDispatcher)

    companion object {
        const val PROBE_PERIOD_MS = 30_000L
        private const val TRANSPORT_RELAY = "RELAY"

        // A protected relay answers 401 to a request without its pair: that broadcast is on air too.
        val ON_AIR_STATUSES = setOf(200, 401)
    }
}
