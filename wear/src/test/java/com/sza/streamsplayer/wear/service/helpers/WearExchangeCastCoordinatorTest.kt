package com.sza.streamsplayer.wear.service.helpers

import android.content.Context
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.sza.streamsplayer.data.exchange.BroadcastEndpointResolver
import com.sza.streamsplayer.data.exchange.DeviceExchangeEnvelope
import com.sza.streamsplayer.data.exchange.EntryStore
import com.sza.streamsplayer.data.exchange.directory.SealedDirectoryOpener
import com.sza.streamsplayer.data.exchange.session.DeviceExchangeControlStream
import com.sza.streamsplayer.wear.data.exchange.WearBroadcastPlaybackResolver
import com.sza.streamsplayer.wear.domain.playback.WearBackgroundSession
import com.sza.streamsplayer.wear.domain.playback.WearBackgroundSessionState
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable

/**
 * S4339: the coordinator's endpoint ownership. Every terminal answer - a `cast-stop` on a pending offer, the
 * answer window's expiry, a decline, a refused start - must release the offer's relay endpoint, while the
 * accepted answer's dismiss must keep it into play. Driven by the real control envelopes on a virtual-time
 * scheduler; the relay resolver, the playback service start and the notification are the seams.
 *
 * S0098: ported onto exchange-core - the envelopes reach the coordinator as the shared control stream's listener.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WearExchangeCastCoordinatorTest {

    private val playbackSessionFlow = MutableStateFlow<WearBackgroundSession?>(null)
    private val notifier = mockk<WearExchangeCastNotifier>()
    private val serviceStarter = mockk<WearCastServiceStarter>()
    private val control = mockk<DeviceExchangeControlStream>()
    private val proxy = mockk<Closeable>(relaxed = true)

    private fun coordinator(scope: CoroutineScope, startsService: Boolean = true): WearExchangeCastCoordinator {
        every { control.addListener(any()) } just runs
        every { control.removeListener(any()) } just runs
        coEvery { control.post(any()) } returns true
        val entries = mockk<EntryStore> { coEvery { getEntry() } returns null }
        val resolver = mockk<WearBroadcastPlaybackResolver> {
            coEvery { resolve(any(), any(), any(), any()) } returns BroadcastEndpointResolver.ResolvedPlayback(
                playUrl = "http://127.0.0.1:41000/listen",
                transport = "RELAY",
                mode = "AUDIO_ONLY",
                targetLatencyMs = 0L,
                isRtspTcp = false,
                closeableProxy = proxy,
                candidateIndex = 0,
            )
        }
        every { notifier.ask(any(), any()) } returns true
        every { notifier.cancel() } just runs
        every { serviceStarter.start(any(), any()) } returns startsService
        return WearExchangeCastCoordinator(
            context = mockk<Context>(relaxed = true),
            control = control,
            entries = entries,
            sealedOpener = mockk<SealedDirectoryOpener>(),
            resolver = resolver,
            notifier = notifier,
            serviceStarter = serviceStarter,
            playbackSession = mockk<WearBackgroundSessionState> { every { session } returns playbackSessionFlow },
            scope = scope,
        )
    }

    @Test
    fun `repeated pending offers withdrawn by cast-stop retain nothing`() = runTest {
        val coordinator = coordinator(backgroundScope)
        val follow = launch { coordinator.follow() }
        runCurrent()

        repeat(3) { round ->
            val broadcastId = "b$round"
            coordinator.onEnvelope(offerEnvelope(broadcastId))
            runCurrent()
            assertEquals(1, coordinator.retainedEndpointCount)

            coordinator.onEnvelope(stopEnvelope(broadcastId))
            runCurrent()
            assertEquals(0, coordinator.retainedEndpointCount)
        }
        follow.cancel()
    }

    @Test
    fun `an accepted offer keeps its endpoint into play and releases it at the stop`() = runTest {
        val coordinator = coordinator(backgroundScope)
        val follow = launch { coordinator.follow() }
        runCurrent()

        coordinator.onEnvelope(offerEnvelope("b1"))
        runCurrent()
        assertEquals(1, coordinator.retainedEndpointCount)

        coordinator.onUserAnswer("b1", accepted = true)
        runCurrent()

        verify { serviceStarter.start(match { it.contains("127.0.0.1") }, "Phone") }
        assertEquals(1, coordinator.retainedEndpointCount)
        assertTrue(coordinator.playing.value)

        coordinator.onEnvelope(stopEnvelope("b1"))
        runCurrent()
        assertEquals(0, coordinator.retainedEndpointCount)
        assertFalse(coordinator.playing.value)
        verify { proxy.close() }
        follow.cancel()
    }

    @Test
    fun `a refused start releases the endpoint and unmarks playing`() = runTest {
        val coordinator = coordinator(backgroundScope, startsService = false)
        val follow = launch { coordinator.follow() }
        runCurrent()

        coordinator.onEnvelope(offerEnvelope("b1"))
        runCurrent()
        coordinator.onUserAnswer("b1", accepted = true)
        runCurrent()

        assertEquals(0, coordinator.retainedEndpointCount)
        assertFalse(coordinator.playing.value)
        verify { notifier.cancel() }
        follow.cancel()
    }

    @Test
    fun `an expired question releases its endpoint`() = runTest {
        val coordinator = coordinator(backgroundScope)
        val follow = launch { coordinator.follow() }
        runCurrent()

        coordinator.onEnvelope(offerEnvelope("b1"))
        runCurrent()
        assertEquals(1, coordinator.retainedEndpointCount)

        advanceTimeBy(WearExchangeCastNotifier.ANSWER_WINDOW_MS)
        runCurrent()

        assertEquals(0, coordinator.retainedEndpointCount)
        verify { notifier.cancel() }
        follow.cancel()
    }

    @Test
    fun `a declined offer releases its endpoint`() = runTest {
        val coordinator = coordinator(backgroundScope)
        val follow = launch { coordinator.follow() }
        runCurrent()

        coordinator.onEnvelope(offerEnvelope("b1"))
        runCurrent()
        assertEquals(1, coordinator.retainedEndpointCount)

        coordinator.onUserAnswer("b1", accepted = false)
        runCurrent()

        assertEquals(0, coordinator.retainedEndpointCount)
        coVerify { control.post(match { it.type == DeviceExchangeEnvelope.TYPE_CAST_ANSWER }) }
        follow.cancel()
    }

    @Test
    fun `an offer with no relay endpoint is declined as unsupported and keeps nothing`() = runTest {
        val coordinator = coordinator(backgroundScope)
        val follow = launch { coordinator.follow() }
        runCurrent()

        coordinator.onEnvelope(offerEnvelope("b1", transport = "HTTP"))
        runCurrent()

        assertEquals(0, coordinator.retainedEndpointCount)
        verify(exactly = 0) { notifier.ask(any(), any()) }
        coVerify { control.post(match { it.string("reason") == "unsupported" }) }
        follow.cancel()
    }

    private fun offerEnvelope(broadcastId: String, transport: String = "RELAY"): DeviceExchangeEnvelope {
        val endpoint = JsonObject().apply {
            addProperty("transport", transport)
            addProperty("mode", "AUDIO_ONLY")
            addProperty("url", "https://phone.example/v2/b/$broadcastId/stream")
        }
        val descriptor = JsonObject().apply {
            addProperty("schemaVersion", 1)
            addProperty("url", "https://phone.example/v2/b/$broadcastId/stream")
            addProperty("title", "Phone")
            addProperty("mode", "AUDIO_ONLY")
            add("endpoints", JsonArray().apply { add(endpoint) })
        }
        val broadcast = JsonObject().apply {
            addProperty("broadcastId", broadcastId)
            addProperty("title", "Phone")
            add("descriptor", descriptor)
        }
        return DeviceExchangeEnvelope.of(DeviceExchangeEnvelope.TYPE_CAST_OFFER) {
            addProperty("fromDeviceId", "phone-1")
            add("broadcast", broadcast)
        }
    }

    private fun stopEnvelope(broadcastId: String): DeviceExchangeEnvelope =
        DeviceExchangeEnvelope.of(DeviceExchangeEnvelope.TYPE_CAST_STOP) {
            addProperty("broadcastId", broadcastId)
        }
}
