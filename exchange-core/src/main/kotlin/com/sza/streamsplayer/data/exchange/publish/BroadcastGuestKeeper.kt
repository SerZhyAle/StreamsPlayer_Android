package com.sza.streamsplayer.data.exchange.publish

/**
 * The guests kept for a broadcast source (contract DEVICE-EXCHANGE item BD): a broadcaster that keeps a source's
 * guests gives them its next broadcast again at each `broadcast-start`. Logins only - a grant's pair and key are made
 * again for every broadcast and never leave memory.
 */
fun interface BroadcastGuestKeeper {
    suspend fun broadcastGuests(sourceKey: String): List<String>
}
