package com.sza.streamsplayer.wear.data.exchange

import com.sza.streamsplayer.data.broadcast.BroadcastAuthDto
import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorDto
import com.sza.streamsplayer.data.exchange.ExchangeConnector
import com.sza.streamsplayer.wear.domain.model.WearNetworkChannel
import com.sza.streamsplayer.wear.domain.repository.WearNetworkChannelMonitor
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/** S0042: the watch denies a protected broadcast outright and says that it is protected (LIVE-BROADCAST item M). */
class WearBroadcastPlaybackResolverTest {
    private val monitor = mockk<WearNetworkChannelMonitor>().also {
        every { it.channel } returns MutableStateFlow(WearNetworkChannel.NONE)
    }
    private val resolver = WearBroadcastPlaybackResolver(object : ExchangeConnector {}, mockk(relaxed = true), monitor)
    private val open = BroadcastDescriptorDto(url = "http://192.0.2.1:8080/live-audio.aac", mode = "AUDIO_ONLY")

    @Test
    fun `a protected broadcast is denied as protected before any network is asked`() = runTest {
        // The network is NONE: had the denial come after the network check, the error would be the generic one.
        try {
            resolver.resolve(open.copy(auth = BroadcastAuthDto(user = "listener")))
            fail("A protected broadcast must be denied")
        } catch (denied: WearProtectedBroadcastException) {
            assertTrue(denied is IOException)
        }
        try {
            resolver.resolve(open.copy(auth = BroadcastAuthDto(scheme = "future", user = "listener")))
            fail("Unknown protection must be denied")
        } catch (_: WearProtectedBroadcastException) {
        }
    }

    @Test
    fun `a refused open on the watch writes one line with its origin and no secret`() = runTest {
        val lines = mutableListOf<String>()
        com.sza.streamsplayer.data.exchange.ExchangeLog.sink = { _, _, message -> lines += message }
        try {
            try {
                resolver.resolve(open.copy(auth = BroadcastAuthDto(user = "listener")),
                    origin = com.sza.streamsplayer.data.exchange.BroadcastDescriptorOrigin.HANDOFF)
                fail("A protected broadcast without a pass must be denied")
            } catch (_: WearProtectedBroadcastException) {
            }
        } finally {
            com.sza.streamsplayer.data.exchange.ExchangeLog.sink = null
        }
        val line = lines.single { it.startsWith("Broadcast open:") }
        assertTrue(line, line.startsWith("Broadcast open: open origin=handoff "))
        assertTrue(line, line.endsWith("result=refused:no-pass"))
        assertFalse(line, line.contains("listener") || line.contains("192.0.2.1") || line.contains("://"))
    }

    @Test
    fun `a descriptor the watch cannot read for another reason keeps the generic refusal`() = runTest {
        try {
            resolver.resolve(open.copy(mode = "AUDIO_VIDEO"))
            fail("A video broadcast is not played on the watch")
        } catch (refused: IOException) {
            assertFalse(refused is WearProtectedBroadcastException)
            assertFalse(refused is WearBroadcastFormatUnsupportedException)
        }
    }

    // STRMOB-0053, LIVE-BROADCAST 1.1: a higher schema is refused whole with the format-unsupported row.
    @Test
    fun `a descriptor of a higher schema is refused as an unsupported format`() = runTest {
        try {
            resolver.resolve(open.copy(schemaVersion = 2))
            fail("A schema 2 descriptor is not played on the watch")
        } catch (refused: IOException) {
            assertTrue(refused is WearBroadcastFormatUnsupportedException)
        }
    }
}
