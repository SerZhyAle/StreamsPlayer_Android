package com.sza.streamsplayer.wear.domain.usecase

import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorDto
import com.sza.streamsplayer.data.exchange.PinnedRelayStatusProbe
import com.sza.streamsplayer.data.exchange.RelayStatusProbe
import com.sza.streamsplayer.wear.data.exchange.WearBroadcastDescriptorStore
import com.sza.streamsplayer.wear.domain.model.WearBroadcastStartState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import timber.log.Timber
import java.io.IOException
import javax.inject.Inject

/**
 * S4692, LIVE-BROADCAST item S: asks the relay of a handed-off pending link whether its broadcast has started. It
 * probes only while collected - the waiting screen's STARTED boundary decides when - once per [PROBE_PERIOD_MS], and
 * stops at the link's `until`. A channel with no stored pending descriptor or no relay has nothing to wait on.
 *
 * Written over [WearBroadcastDescriptorStore], which keeps the shared descriptor with its `pending` member
 * (STRMOB-0166), where FastMediaSorter reads its pass store's JSON; the relay is asked through the shared probe.
 */
class WatchWearBroadcastStartUseCase internal constructor(
    private val descriptors: WearBroadcastDescriptorStore,
    private val probe: RelayStatusProbe,
    private val nowMs: () -> Long,
    private val ioDispatcher: CoroutineDispatcher,
) {

    @Inject
    constructor(descriptors: WearBroadcastDescriptorStore, probe: PinnedRelayStatusProbe) :
        this(descriptors, probe, System::currentTimeMillis, Dispatchers.IO)

    /** The epoch millis of the stored descriptor's `pending.until`, or null when [channelUrl] is not waiting. */
    suspend fun pendingUntilMs(channelUrl: String): Long? = stored(channelUrl)?.pending?.untilMs()

    operator fun invoke(channelUrl: String): Flow<WearBroadcastStartState> = flow {
        val stored = stored(channelUrl)
        val untilMs = stored?.pending?.untilMs()
        val relay = stored?.getEffectiveEndpoints()
            ?.firstOrNull { it.transport.equals(TRANSPORT_RELAY, ignoreCase = true) }
        var state: WearBroadcastStartState = WearBroadcastStartState.Expired
        if (untilMs != null && relay != null) state = WearBroadcastStartState.Waiting(untilMs)
        if (state == WearBroadcastStartState.Expired) emit(state)
        while (state is WearBroadcastStartState.Waiting) {
            state = when {
                nowMs() >= state.untilMs -> WearBroadcastStartState.Expired
                probe.status(requireNotNull(relay)) in ON_AIR_STATUSES -> WearBroadcastStartState.Started
                else -> state
            }
            emit(state)
            if (state is WearBroadcastStartState.Waiting) delay(PROBE_PERIOD_MS)
        }
    }.flowOn(ioDispatcher)

    // A stored entry that no longer opens (its key is gone) has nothing to wait on; the player reports it as ever.
    private suspend fun stored(channelUrl: String): BroadcastDescriptorDto? = try {
        descriptors.get(channelUrl)
    } catch (e: IOException) {
        Timber.w("WatchWearBroadcastStartUseCase: the stored broadcast did not open - %s", e.javaClass.simpleName)
        null
    }

    companion object {
        const val PROBE_PERIOD_MS = 30_000L
        private const val TRANSPORT_RELAY = "RELAY"

        // A protected relay answers 401 to a request without its pair: that broadcast is on air too. A 503 is a
        // started broadcast with nothing uploaded yet, so Play is offered only once there is something to play.
        val ON_AIR_STATUSES = setOf(200, 401)
    }
}
