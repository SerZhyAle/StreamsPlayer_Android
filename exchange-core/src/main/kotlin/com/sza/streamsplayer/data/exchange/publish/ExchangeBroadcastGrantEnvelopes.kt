package com.sza.streamsplayer.data.exchange.publish

import com.google.gson.JsonObject
import com.sza.streamsplayer.data.exchange.DeviceExchangeEnvelope
import com.sza.streamsplayer.data.security.e2e.E2eRecipient
import com.sza.streamsplayer.data.security.e2e.E2eSealedBox
import com.sza.streamsplayer.data.security.e2e.E2eSelf

/**
 * The broadcast half of the `grant` and `ungrant` envelopes of contract DEVICE-EXCHANGE item BD, and the box rule of
 * item DJ they are sealed by. Carried from FastMediaSorter's `ExchangeGrantEnvelopes.broadcastGrant` / `ungrant` and
 * `ExchangeGrantSealing.box`; the resource half belongs to a role this product does not declare.
 */
object ExchangeBroadcastGrantEnvelopes {

    /**
     * The `grant` of a live broadcast to [guest] (items BD, DJ, DK): [payload] - `{credentials, relayKey, tunnelPin}`
     * - goes only inside the box [seal] makes for the guest's devices; with no box there is no grant (item DP).
     */
    fun broadcastGrant(
        grantId: String,
        guest: String,
        broadcastId: String,
        payload: JsonObject,
        seal: (payload: JsonObject) -> JsonObject?,
    ): DeviceExchangeEnvelope? {
        val box = seal(payload) ?: return null
        return DeviceExchangeEnvelope.of(DeviceExchangeEnvelope.TYPE_GRANT) {
            addProperty(DeviceExchangeEnvelope.KEY_GRANT_ID, grantId)
            addProperty(DeviceExchangeEnvelope.KEY_GUEST, guest)
            addProperty(KEY_BROADCAST_ID, broadcastId)
            add(KEY_SEALED, box)
        }
    }

    fun ungrant(grantId: String): DeviceExchangeEnvelope =
        DeviceExchangeEnvelope.of(DeviceExchangeEnvelope.TYPE_UNGRANT) {
            addProperty(DeviceExchangeEnvelope.KEY_GRANT_ID, grantId)
        }

    /**
     * The box [grantId]'s `grant` carries now, or null when none may go. [audience] maps each `grantId` to the guest's
     * devices from the member's `directory` and is null until that directory arrives. A grant the server does not
     * list yet gets the registering box, because the guest's devices arrive only once the server holds the grant; a
     * listed grant never does, since that box would replace the one the guest opens. A guest with no capable device
     * gets none.
     */
    fun box(
        grantId: String,
        self: E2eSelf,
        audience: Map<String, List<E2eRecipient>>?,
        payload: JsonObject,
    ): JsonObject? {
        val context = E2eSealedBox.grantContext(grantId)
        val to = audience?.get(grantId)
        return when {
            audience == null -> null
            to == null -> E2eSealedBox.registration(context, self)
            else -> to.takeIf { it.isNotEmpty() }?.let { E2eSealedBox.seal(payload, context, self, it) }
        }
    }

    /** The refusal reasons a `grant` is answered with; any other reason is not a grant's. */
    val GRANT_REFUSALS = setOf(
        DeviceExchangeEnvelope.REASON_UNAVAILABLE,
        DeviceExchangeEnvelope.REASON_NOT_PERMITTED,
    )

    private const val KEY_BROADCAST_ID = "broadcastId"
    private const val KEY_SEALED = "sealed"
}
