package com.sza.streamsplayer.data.exchange

import com.sza.streamsplayer.data.broadcast.BroadcastEndpointDto
import java.io.IOException
import java.net.URI
import java.util.Locale

/**
 * Which route needed what when none of a broadcast's endpoints could be played (DEVICE-EXCHANGE 27 item DK with
 * LIVE-BROADCAST item M): a person is told why, not only that the broadcast is "not available".
 *
 * The answer is read from the endpoints alone, so the phone and the watch name the same reason for the same
 * descriptor, and no network is touched to find it.
 */
enum class BroadcastRouteRefusal {
    /** A route through the server is sealed and this device holds no key for it: the record's box was not opened here. */
    SEALED_KEYS_MISSING,

    /** Every route is an address on the network of the broadcasting device and none answered. */
    OWN_NETWORK_ONLY,

    /** Routes through the server were open to this device, or an address is not a local one, and nothing answered. */
    NOT_REACHED;

    companion object {
        private val DIRECT = setOf("HTTP", "RTSP")
        private val IPV4 = Regex("""(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})""")

        /** [endpoints] are the ones this device can play at all, in the order the walk tried them. */
        fun of(endpoints: List<BroadcastEndpointDto>): BroadcastRouteRefusal = when {
            endpoints.any { sealedWithoutKey(it) } -> SEALED_KEYS_MISSING
            endpoints.isNotEmpty() && endpoints.all { onOwnNetwork(it) } -> OWN_NETWORK_ONLY
            else -> NOT_REACHED
        }

        // The same test the walk applies: a sealed `RELAY` needs `seal.key`, a sealed `TUNNEL` needs `seal.pin`, and a
        // seal version this build does not read is a different problem, never "keys not opened". A route through the
        // server with no seal at all is never played (item DP), so it too lacks the key it would need.
        private fun sealedWithoutKey(endpoint: BroadcastEndpointDto): Boolean {
            val transport = endpoint.transport.uppercase(Locale.ROOT)
            if (transport != "RELAY" && transport != "TUNNEL") return false
            val seal = endpoint.seal ?: return true
            if (!seal.isKnown) return false
            return if (transport == "RELAY") seal.key.isNullOrBlank() else seal.pin.isNullOrBlank()
        }

        // A direct endpoint is published at a LAN address of the producer (LIVE-BROADCAST 2.1). One at a public address
        // is not "on its own network", so only a literal private address or a `.local` name says so; no name is resolved.
        private fun onOwnNetwork(endpoint: BroadcastEndpointDto): Boolean {
            if (endpoint.transport.uppercase(Locale.ROOT) !in DIRECT) return false
            val host = runCatching { URI(endpoint.url).host }.getOrNull()
                ?.removeSurrounding("[", "]")?.lowercase(Locale.ROOT) ?: return false
            if (host.endsWith(".local")) return true
            val v4 = IPV4.matchEntire(host)?.groupValues?.drop(1)?.map { it.toInt() }
            if (v4 != null) {
                val (a, b) = v4
                return a == 10 || a == 127 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254)
            }
            return host.startsWith("fe80:") || host.startsWith("fc") && ':' in host || host.startsWith("fd") && ':' in host
        }
    }
}

/** The walk over a descriptor's endpoints found nothing to play; [refusal] says which route needed what. */
class BroadcastNoRouteException(val refusal: BroadcastRouteRefusal) : IOException("Broadcast not available")
