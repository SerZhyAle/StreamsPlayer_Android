package com.sza.streamsplayer.data.exchange

import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorDto
import com.sza.streamsplayer.data.broadcast.BroadcastEndpointDto
import com.sza.streamsplayer.data.broadcast.BroadcastSealDto
import com.sza.streamsplayer.data.security.e2e.E2eBytes
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * S0032 scope 6, DEVICE-EXCHANGE 27 item DP, carried from FastMediaSorter S4675: a route through the server is never
 * played without its seal, and the refusal happens before the server is dialled.
 */
class BroadcastEndpointResolverSealTest {

    private var dials = 0

    private val connector = object : ExchangeConnector {
        override fun connect(host: String, port: Int, trust: ExchangeTrust): ExchangeConnection {
            dials++
            throw java.io.IOException("not reached in this test")
        }
    }

    private val trust = object : BroadcastEndpointTrust {
        override fun getPinnedFingerprint(channelKey: String, hostPort: String): String? = null
        override suspend fun verifyOrPrompt(
            channelKey: String, hostPort: String, presentedFingerprint: String,
            promptUser: suspend (String) -> Boolean,
        ) = false
    }

    private val resolver = BroadcastEndpointResolver(connector, trust, supports = { _, _ -> true })

    private fun relay(seal: BroadcastSealDto?) = BroadcastEndpointDto(
        url = "https://x.example:443/v2/b/id/stream", transport = "RELAY", seal = seal,
    )

    private fun tunnel(seal: BroadcastSealDto?) = BroadcastEndpointDto(
        url = "fmsx://x.example:443/b/id/http", transport = "TUNNEL", inner = "http://192.168.1.20:8080/live", seal = seal,
    )

    private fun descriptor(vararg endpoints: BroadcastEndpointDto) =
        BroadcastDescriptorDto(url = "http://192.168.1.20:8080/live", mode = "AUDIO_ONLY", endpoints = endpoints.toList())

    @Test
    fun `an unsealed relay or tunnel is refused without dialling the server`() = runTest {
        assertNull(resolver.resolveNext(descriptor(relay(null), tunnel(null))))
        assertEquals(0, dials)
    }

    @Test
    fun `a seal without its key or pin, or with a key of the wrong length, is refused without dialling`() = runTest {
        val shortKey = E2eBytes.b64url(ByteArray(16) { 1 })
        assertNull(resolver.resolveNext(descriptor(
            relay(BroadcastSealDto(v = 1)),
            relay(BroadcastSealDto(v = 1, key = shortKey)),
            relay(BroadcastSealDto(v = 2, key = E2eBytes.b64url(ByteArray(32) { 1 }))),
            tunnel(BroadcastSealDto(v = 1)),
            tunnel(BroadcastSealDto(v = 1, pin = " ")),
        )))
        assertEquals(0, dials)
    }

    @Test
    fun `a direct endpoint that carries a seal is refused`() = runTest {
        val lan = BroadcastEndpointDto(url = "http://192.168.1.20:8080/live", transport = "HTTP",
            seal = BroadcastSealDto(v = 1, key = E2eBytes.b64url(ByteArray(32) { 1 })))
        assertNull(resolver.resolveNext(descriptor(lan)))
    }

    @Test
    fun `a sealed relay with its key and a sealed tunnel with its pin go on to dial the server`() = runTest {
        val key = E2eBytes.b64url(ByteArray(32) { 1 })
        assertNull(resolver.resolveNext(descriptor(
            relay(BroadcastSealDto(v = 1, key = key)),
            tunnel(BroadcastSealDto(v = 1, pin = "SHA256:pin")),
        )))
        assertEquals(2, dials)
    }
}
