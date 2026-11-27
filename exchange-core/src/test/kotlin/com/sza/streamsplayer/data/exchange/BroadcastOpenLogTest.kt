package com.sza.streamsplayer.data.exchange

import com.google.gson.Gson
import com.sza.streamsplayer.data.broadcast.BroadcastAuthDto
import com.sza.streamsplayer.data.broadcast.BroadcastCredentialsDto
import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorDto
import com.sza.streamsplayer.data.broadcast.BroadcastEndpointDto
import com.sza.streamsplayer.data.broadcast.BroadcastPendingDto
import com.sza.streamsplayer.data.broadcast.BroadcastSealDto
import com.sza.streamsplayer.data.security.e2e.E2eBytes
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The broadcast open line (LIVE-BROADCAST items M and R, DEVICE-EXCHANGE 6.3): one line per call of the walk, the
 * descriptor's shape and each endpoint's verdict in the descriptor's own order, and nothing a reader could use to
 * reach, open or answer the broadcast.
 */
class BroadcastOpenLogTest {

    private val lines = mutableListOf<String>()

    @Before
    fun plant() {
        ExchangeLog.sink = { _, cause, message ->
            lines += message
            cause?.message?.let(lines::add)
        }
    }

    @After
    fun uproot() {
        ExchangeLog.sink = null
    }

    private val connector = object : ExchangeConnector {
        override fun connect(host: String, port: Int, trust: ExchangeTrust): ExchangeConnection =
            throw java.io.IOException("server not reached in this test")
    }

    private val trust = object : BroadcastEndpointTrust {
        override fun getPinnedFingerprint(channelKey: String, hostPort: String): String? = null
        override suspend fun verifyOrPrompt(
            channelKey: String, hostPort: String, presentedFingerprint: String,
            promptUser: suspend (String) -> Boolean,
        ) = false
    }

    private val resolver = BroadcastEndpointResolver(connector, trust, supports = { _, transport -> transport != "P2P" })

    private val groupKey = E2eBytes.b64url(ByteArray(32) { 7 })

    private val endpoints = listOf(
        BroadcastEndpointDto(url = "p2p://node.example/peer", transport = "P2P"),
        BroadcastEndpointDto(url = "https://relay.example:8443/v2/b/clear-broadcast-id/stream", transport = "RELAY",
            seal = BroadcastSealDto(v = 1, key = groupKey)),
        BroadcastEndpointDto(url = "fmsx://tunnel.example:443/b/clear-broadcast-id/http", transport = "TUNNEL",
            inner = "http://192.168.1.20:8080/live", seal = BroadcastSealDto(v = 1)),
        BroadcastEndpointDto(url = "http://192.168.1.20:8080/live", transport = "HTTP"),
        BroadcastEndpointDto(url = "http://192.168.1.21:8080/after", transport = "HTTP"),
    )

    private val descriptor = BroadcastDescriptorDto(
        url = "http://192.168.1.20:8080/live?token=private-token",
        mode = "AUDIO_ONLY",
        sourceId = "source-device-7",
        endpoints = endpoints,
        auth = BroadcastAuthDto(user = "listener-name"),
        credentials = BroadcastCredentialsDto(user = "listener-name", password = "s3cret-pass"),
        pending = BroadcastPendingDto("2026-12-01T18:00:00Z"),
    )

    private val secrets = listOf(
        "://", "192.168.1.", "relay.example", "tunnel.example", "node.example", "clear-broadcast-id", "private-token",
        "listener-name", "s3cret-pass", groupKey, "source-device-7", "2026-12-01",
    )

    // Exactly one open line per call; every captured line, the walk's other lines included, is checked for secrets.
    private fun openLine(): String {
        lines.forEach { assertNoSecret(it) }
        return lines.single { it.startsWith("Broadcast open:") }
    }

    private fun assertNoSecret(line: String) = secrets.forEach { secret ->
        assertFalse("A log line carries '$secret': $line", line.contains(secret))
    }

    @Test
    fun `one open writes one line with the shape and every endpoint's verdict in the descriptor's order`() = runTest {
        val resolved = resolver.resolveNext(descriptor, origin = BroadcastDescriptorOrigin.LINK)

        assertEquals(2, resolved?.candidateIndex)
        val line = openLine()
        val bid = ExchangeTunnelProxy.hashId("clear-broadcast-id")
        assertTrue(line, line.startsWith("Broadcast open: open origin=link ref=" + ExchangeTunnelProxy.hashId(descriptor.url)))
        assertTrue(line, line.contains(" schema=1 mode=AUDIO_ONLY auth=password-v1 pending=yes endpoints=5"))
        assertTrue(line, line.contains("| #0 other AUDIO_ONLY seal=none -> unsupported"))
        assertTrue(line, line.contains("| #1 RELAY AUDIO_ONLY seal=v1 key=held pin=none bid=$bid -> unreached"))
        assertTrue(line, line.contains("| #2 TUNNEL AUDIO_ONLY seal=v1 key=none pin=none bid=$bid -> no-pin"))
        assertTrue(line, line.contains("| #3 HTTP AUDIO_ONLY seal=none -> played"))
        assertTrue(line, line.contains("| #4 HTTP AUDIO_ONLY seal=none -> untried"))
        assertTrue(line, line.endsWith("| result=played endpoint=3 candidate=2"))
        assertNoSecret(line)
    }

    @Test
    fun `a retry names where it starts and marks the endpoints an earlier call tried`() = runTest {
        val resolved = resolver.resolveNext(descriptor, startIndex = 3)

        assertEquals(3, resolved?.candidateIndex)
        val line = openLine()
        assertTrue(line, line.startsWith("Broadcast open: retry from=3 origin=unrecorded "))
        assertTrue(line, line.contains("#0 other AUDIO_ONLY seal=none -> unsupported"))
        assertTrue(line, line.contains("-> earlier | #2"))
        assertTrue(line, line.contains("#3 HTTP AUDIO_ONLY seal=none -> earlier"))
        assertTrue(line, line.contains("#4 HTTP AUDIO_ONLY seal=none -> played"))
        assertTrue(line, line.endsWith("result=played endpoint=4 candidate=3"))
        assertNoSecret(line)
    }

    @Test
    fun `endpoints a caller does not admit keep their place in the line`() = runTest {
        val resolved = resolver.resolveNext(descriptor, origin = BroadcastDescriptorOrigin.HANDOFF,
            admits = { it.transport == "RELAY" })

        assertNull(resolved)
        val line = openLine()
        assertTrue(line, line.contains("origin=handoff"))
        assertTrue(line, line.contains("#1 RELAY AUDIO_ONLY seal=v1 key=held pin=none"))
        assertTrue(line, line.contains("-> unreached | #2 TUNNEL"))
        assertTrue(line, line.contains("#3 HTTP AUDIO_ONLY seal=none -> excluded"))
        assertTrue(line, line.contains("#4 HTTP AUDIO_ONLY seal=none -> excluded"))
        assertTrue(line, line.endsWith("| result=none"))
        assertNoSecret(line)
    }

    @Test
    fun `a value outside the allowlist is written as other and never echoed`() = runTest {
        val odd = BroadcastDescriptorDto(
            url = "http://192.168.1.20:8080/odd",
            mode = "hologram via relay.example",
            auth = BroadcastAuthDto(scheme = "x-custom-scheme listener-name", user = "listener-name"),
            endpoints = listOf(
                BroadcastEndpointDto(url = "http://192.168.1.20:8080/odd", transport = "WEIRD relay.example",
                    mode = "AUDIO_ONLY"),
                BroadcastEndpointDto(url = "https://relay.example/v2/b/clear-broadcast-id/stream", transport = "RELAY",
                    seal = BroadcastSealDto(v = 9, key = groupKey)),
            ),
        )

        assertNull(resolver.resolveNext(odd, origin = BroadcastDescriptorOrigin.DIRECTORY))

        val line = openLine()
        assertTrue(line, line.contains("mode=other auth=other pending=no endpoints=2"))
        assertTrue(line, line.contains("#0 other AUDIO_ONLY seal=none -> transport"))
        assertTrue(line, line.contains("#1 RELAY AUDIO_ONLY seal=unknown key=held pin=none"))
        assertTrue(line, line.contains("-> seal-version"))
        assertFalse(line, line.contains("hologram"))
        assertFalse(line, line.contains("WEIRD"))
        assertFalse(line, line.contains("x-custom"))
        assertNoSecret(line)
    }

    @Test
    fun `an open refused before the walk writes the same shape with its reason`() {
        BroadcastOpenLog.refused(descriptor, BroadcastDescriptorOrigin.CAST, 0, BroadcastOpenLog.REFUSED_PASSWORD)

        val line = openLine()
        assertTrue(line, line.startsWith("Broadcast open: open origin=cast "))
        assertTrue(line, line.contains("auth=password-v1 pending=yes endpoints=5"))
        assertFalse(line, line.contains(" -> "))
        assertTrue(line, line.endsWith("| result=refused:password-needed"))
        assertNoSecret(line)
    }

    @Test
    fun `a descriptor Gson built without endpoint members is still described`() {
        val partial = Gson().fromJson(
            """{"url":"http://192.168.1.20:8080/live","mode":"AUDIO_ONLY","endpoints":[{"url":"http://192.168.1.20:8080/x"}]}""",
            BroadcastDescriptorDto::class.java,
        )
        assertNotNull(partial)

        BroadcastOpenLog.refused(partial, BroadcastDescriptorOrigin.UNRECORDED, 0, BroadcastOpenLog.REFUSED_FORMAT)

        val line = openLine()
        assertTrue(line, line.contains("| #0 "))
        assertTrue(line, line.endsWith("result=refused:format"))
        assertNoSecret(line)
    }

    @Test
    fun `a stored origin label reads back and anything else is unrecorded`() {
        BroadcastDescriptorOrigin.entries.forEach { assertEquals(it, BroadcastDescriptorOrigin.fromLabel(it.label)) }
        assertEquals(BroadcastDescriptorOrigin.UNRECORDED, BroadcastDescriptorOrigin.fromLabel(null))
        assertEquals(BroadcastDescriptorOrigin.UNRECORDED, BroadcastDescriptorOrigin.fromLabel("LINK"))
    }
}
