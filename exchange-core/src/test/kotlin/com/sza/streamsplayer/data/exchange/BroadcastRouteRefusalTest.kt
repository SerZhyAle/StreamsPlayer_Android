package com.sza.streamsplayer.data.exchange

import com.google.gson.Gson
import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorDto
import com.sza.streamsplayer.data.broadcast.BroadcastEndpointDto
import com.sza.streamsplayer.data.broadcast.BroadcastSealDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** S0042: which route needed what when a broadcast of the account directory has no endpoint to play. */
class BroadcastRouteRefusalTest {

    private fun lanRtsp() = BroadcastEndpointDto(url = "rtsp://192.168.1.20:8554/live", transport = "RTSP")

    private fun lanHttp() = BroadcastEndpointDto(url = "http://192.168.1.20:8080/live", transport = "HTTP")

    private fun relay(seal: BroadcastSealDto?) = BroadcastEndpointDto(
        url = "https://x.example:443/v2/b/id/stream", transport = "RELAY", seal = seal,
    )

    private fun tunnel(seal: BroadcastSealDto?) = BroadcastEndpointDto(
        url = "fmsx://x.example:443/b/id/rtsp", transport = "TUNNEL", inner = "rtsp://192.168.1.20:8554/live", seal = seal,
    )

    @Test
    fun `a sealed relay without its key and a sealed tunnel without its pin are the keys not opened here`() {
        assertEquals(BroadcastRouteRefusal.SEALED_KEYS_MISSING,
            BroadcastRouteRefusal.of(listOf(lanHttp(), relay(BroadcastSealDto(v = 1)))))
        assertEquals(BroadcastRouteRefusal.SEALED_KEYS_MISSING,
            BroadcastRouteRefusal.of(listOf(lanRtsp(), tunnel(BroadcastSealDto(v = 1)))))
        assertEquals(BroadcastRouteRefusal.SEALED_KEYS_MISSING,
            BroadcastRouteRefusal.of(listOf(relay(BroadcastSealDto(v = 1, key = "  ")))))
        assertEquals(BroadcastRouteRefusal.SEALED_KEYS_MISSING,
            BroadcastRouteRefusal.of(listOf(tunnel(BroadcastSealDto(v = 1, pin = "")))))
    }

    @Test
    fun `routes through the server that hold their keys and did not answer are not reached`() {
        assertEquals(BroadcastRouteRefusal.NOT_REACHED,
            BroadcastRouteRefusal.of(listOf(lanRtsp(), tunnel(BroadcastSealDto(v = 1, pin = "pin")))))
        assertEquals(BroadcastRouteRefusal.NOT_REACHED,
            BroadcastRouteRefusal.of(listOf(relay(BroadcastSealDto(v = 1, key = "key")))))
        assertEquals(BroadcastRouteRefusal.NOT_REACHED, BroadcastRouteRefusal.of(emptyList()))
    }

    @Test
    fun `an unsealed route through the server lacks the key it would need, since it is never played (item DP)`() {
        assertEquals(BroadcastRouteRefusal.SEALED_KEYS_MISSING, BroadcastRouteRefusal.of(listOf(relay(null))))
        assertEquals(BroadcastRouteRefusal.SEALED_KEYS_MISSING,
            BroadcastRouteRefusal.of(listOf(lanRtsp(), tunnel(null))))
    }

    @Test
    fun `a broadcast offered on the network of the broadcasting device only says so`() {
        assertEquals(BroadcastRouteRefusal.OWN_NETWORK_ONLY, BroadcastRouteRefusal.of(listOf(lanRtsp())))
        assertEquals(BroadcastRouteRefusal.OWN_NETWORK_ONLY, BroadcastRouteRefusal.of(listOf(lanHttp(), lanRtsp())))
    }

    @Test
    fun `only a local address is said to be on the network of the broadcasting device`() {
        fun http(host: String) = BroadcastEndpointDto(url = "http://$host:8080/live", transport = "HTTP")
        listOf("10.0.0.5", "172.16.4.1", "172.31.255.1", "192.168.0.9", "169.254.3.3", "127.0.0.1", "studio.local",
            "[fe80::1]", "[fd12:3456::7]").forEach {
            assertEquals(it, BroadcastRouteRefusal.OWN_NETWORK_ONLY, BroadcastRouteRefusal.of(listOf(http(it))))
        }
        // A public address, a name that is not resolved here and a private-looking address outside the ranges.
        listOf("203.0.113.8", "172.32.0.1", "172.15.0.1", "radio.example", "[2001:db8::1]").forEach {
            assertEquals(it, BroadcastRouteRefusal.NOT_REACHED, BroadcastRouteRefusal.of(listOf(http(it))))
        }
    }

    @Test
    fun `a seal version this build does not read is never reported as keys not opened`() {
        val future = BroadcastSealDto(v = 2)
        assertEquals(BroadcastRouteRefusal.NOT_REACHED, BroadcastRouteRefusal.of(listOf(lanRtsp(), tunnel(future))))
        assertEquals(BroadcastRouteRefusal.NOT_REACHED, BroadcastRouteRefusal.of(listOf(relay(future))))
    }

    @Test
    fun `the resolver reads the refusal of a descriptor from the endpoints it can play`() {
        val resolver = BroadcastEndpointResolver(
            object : ExchangeConnector {},
            object : BroadcastEndpointTrust {
                override fun getPinnedFingerprint(channelKey: String, hostPort: String): String? = null
                override suspend fun verifyOrPrompt(
                    channelKey: String, hostPort: String, presentedFingerprint: String,
                    promptUser: suspend (String) -> Boolean,
                ) = false
            },
            supports = { _, transport -> transport != "RELAY" },
        )
        // The case of the ticket: a protected broadcast of the directory with a LAN RTSP endpoint and a sealed tunnel.
        val sealed = descriptor(lanRtsp(), tunnel(BroadcastSealDto(v = 1)))
        assertEquals(BroadcastRouteRefusal.SEALED_KEYS_MISSING, resolver.refusalOf(sealed))
        // The box was opened here: the pin is on the endpoint, so the refusal is no question of keys.
        val opened = descriptor(lanRtsp(), tunnel(BroadcastSealDto(v = 1, pin = "pin")))
        assertEquals(BroadcastRouteRefusal.NOT_REACHED, resolver.refusalOf(opened))
        // A sealed relay the receiver cannot play at all is left out of the answer.
        val unplayable = descriptor(lanRtsp(), relay(BroadcastSealDto(v = 1)))
        assertEquals(BroadcastRouteRefusal.OWN_NETWORK_ONLY, resolver.refusalOf(unplayable))
    }

    @Test
    fun `the exception carries the refusal and a message that holds no key`() {
        val error = BroadcastNoRouteException(BroadcastRouteRefusal.OWN_NETWORK_ONLY)
        assertEquals(BroadcastRouteRefusal.OWN_NETWORK_ONLY, error.refusal)
        assertTrue(error is java.io.IOException)
        assertEquals("Broadcast not available", error.message)
    }

    private fun descriptor(vararg endpoints: BroadcastEndpointDto) = Gson().fromJson(
        Gson().toJson(
            BroadcastDescriptorDto(url = "rtsp://192.168.1.20:8554/live", mode = "AUDIO_ONLY", endpoints = endpoints.toList()),
        ),
        BroadcastDescriptorDto::class.java,
    )
}
