package com.sza.streamsplayer.domain.player

import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorDto
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import java.net.URI
import java.util.Locale

/**
 * LIVE-BROADCAST items T and U with DEVICE-EXCHANGE items DX and 7.4: the account directory's word on a broadcast, as
 * the receiver runtime hears it on the control stream - removed (`broadcast-end`, a `changed` removal) or announced
 * again (a `changed` upsert). A player reads it from the moment it plays a broadcast, so an old word never ends a new
 * playback; this replaces FastMediaSorter's ObserveBroadcastRemovalUseCase (S4444), whose account listing this tree
 * does not carry. Memory only: a broadcast id is a capability (DEVICE-EXCHANGE 6.3) and is never written to a log.
 */
object BroadcastDirectoryEnds {

    private class Word(val broadcastId: String, val removed: Boolean)

    private val words = MutableSharedFlow<Word>(extraBufferCapacity = BUFFER)

    fun onRemoved(broadcastId: String) {
        if (broadcastId.isNotBlank()) words.tryEmit(Word(broadcastId, removed = true))
    }

    fun onAnnounced(broadcastId: String) {
        if (broadcastId.isNotBlank()) words.tryEmit(Word(broadcastId, removed = false))
    }

    /** True each time the directory removes [broadcastId], false each time it announces it again. */
    fun removals(broadcastId: String): Flow<Boolean> =
        words.filter { it.broadcastId == broadcastId }.map { it.removed }

    /**
     * The id the directory knows [descriptor] by: it rides the path of a relay (`/v2/b/<id>/stream`) or a tunnel
     * (`/b/<id>/<scheme>`) endpoint. Null for a descriptor with no route through a server - one played with no
     * directory has no removal to read (item U).
     */
    fun broadcastIdOf(descriptor: BroadcastDescriptorDto): String? =
        descriptor.getEffectiveEndpoints().firstNotNullOfOrNull { endpoint ->
            val path = runCatching { URI(endpoint.url).rawPath }.getOrNull() ?: return@firstNotNullOfOrNull null
            when (endpoint.transport.uppercase(Locale.ROOT)) {
                "RELAY" -> path.substringAfter(RELAY_PREFIX, "").substringBefore('/')
                "TUNNEL" -> path.split('/').getOrNull(2)
                else -> null
            }?.takeIf { it.isNotBlank() }
        }

    private const val BUFFER = 16
    private const val RELAY_PREFIX = "/v2/b/"
}
