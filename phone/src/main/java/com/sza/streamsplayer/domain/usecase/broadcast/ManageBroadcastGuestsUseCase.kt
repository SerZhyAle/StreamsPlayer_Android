package com.sza.streamsplayer.domain.usecase.broadcast

import com.sza.streamsplayer.data.exchange.DeviceExchangeAccountEntry
import com.sza.streamsplayer.data.exchange.publish.BroadcastExchangePublisher
import com.sza.streamsplayer.data.exchange.publish.ExchangeBroadcastGrants
import com.sza.streamsplayer.data.repository.settings.ExchangeGrantRepository
import com.sza.streamsplayer.domain.model.ExchangeBroadcastGrant
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/**
 * The live broadcast's guests (contract DEVICE-EXCHANGE item BD): gives the announced broadcast to a `guest` login
 * of the same server, keeps that guest for the broadcast's source so the next broadcast of it is given again, and
 * withdraws one grant alone.
 *
 * Ported from FastMediaSorter; the exchange publisher, which carries this product's control stream, takes the place
 * of the donor's announcer and tunnel manager.
 */
class ManageBroadcastGuestsUseCase @Inject constructor(
    private val broadcastGrants: ExchangeBroadcastGrants,
    private val publisher: BroadcastExchangePublisher,
    private val store: ExchangeGrantRepository,
) {

    val grants: StateFlow<List<ExchangeBroadcastGrant>> get() = broadcastGrants.grants

    /** A broadcast can be given only while it is announced through an exchange server. */
    val available: Boolean get() = publisher.announcedBroadcastId != null

    /**
     * False for a malformed login, with no announced broadcast, when the guest already holds this broadcast or the
     * relay has no room for another key.
     */
    suspend fun give(guest: String): Boolean {
        val login = guest.trim()
        val broadcastId = publisher.announcedBroadcastId
        val sourceKey = publisher.announcedSourceKey
        val added = if (DeviceExchangeAccountEntry.isValidLogin(login) && broadcastId != null && sourceKey != null) {
            broadcastGrants.add(broadcastId, login)?.also { store.keepBroadcastGuest(sourceKey, login) }
        } else {
            null
        }
        added?.let { publisher.resendGrants() }
        return added != null
    }

    /** The guest's pair and relay key go at once; the server is told when a control stream is live. */
    suspend fun withdraw(grantId: String) {
        val grant = broadcastGrants.grants.value.firstOrNull { it.grantId == grantId } ?: return
        broadcastGrants.remove(grantId)
        publisher.announcedSourceKey?.let { store.forgetBroadcastGuest(it, grant.guest) }
        publisher.ungrant(grantId)
    }
}
