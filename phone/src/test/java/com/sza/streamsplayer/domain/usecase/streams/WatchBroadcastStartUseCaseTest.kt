package com.sza.streamsplayer.domain.usecase.streams

import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorDto
import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorStore
import com.sza.streamsplayer.data.broadcast.BroadcastEndpointDto
import com.sza.streamsplayer.data.broadcast.BroadcastPendingDto
import com.sza.streamsplayer.data.broadcast.BroadcastSealDto
import com.sza.streamsplayer.data.exchange.RelayStatusProbe
import com.sza.streamsplayer.domain.model.BroadcastStartState
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

/** S4247, LIVE-BROADCAST item S: a waiting row asks its relay for the start while collected, and stops at until. */
@OptIn(ExperimentalCoroutinesApi::class)
class WatchBroadcastStartUseCaseTest {

    private val probe = mockk<RelayStatusProbe>()
    private val descriptors = mockk<BroadcastDescriptorStore>(relaxUnitFun = true)

    @Test
    fun notFoundThenOk_waitsThenStarts() = runTest {
        every { descriptors.getByUrl(URL) } returns pending()
        every { probe.status(any()) } returnsMany listOf(404, 200)

        val states = useCase(this).invoke(URL).toList()

        assertEquals(listOf(waiting, BroadcastStartState.Started), states)
        verify(exactly = 1) { descriptors.clearPending(URL) }
    }

    @Test
    fun startedWithoutUploadKeepsWaiting_andAProtectedRelayHasStarted() = runTest {
        every { descriptors.getByUrl(URL) } returns pending()
        every { probe.status(any()) } returnsMany listOf(503, 401)

        val states = useCase(this).invoke(URL).toList()

        assertEquals(listOf(waiting, BroadcastStartState.Started), states)
    }

    @Test
    fun passedExpiry_expiresWithoutAProbe() = runTest {
        every { descriptors.getByUrl(URL) } returns pending()

        val states = useCase(this, startMs = UNTIL_MS).invoke(URL).toList()

        assertEquals(listOf(BroadcastStartState.Expired), states)
        verify(exactly = 0) { probe.status(any()) }
        verify(exactly = 1) { descriptors.clearPending(URL) }
    }

    @Test
    fun waitingEndsExpiredAtUntil_withNoProbeAfterIt() = runTest {
        every { descriptors.getByUrl(URL) } returns pending()
        every { probe.status(any()) } returns 404

        val states = useCase(this, startMs = UNTIL_MS - PERIOD_MS - 1).invoke(URL).toList()

        assertEquals(listOf(waiting, waiting, BroadcastStartState.Expired), states)
        verify(exactly = 2) { probe.status(any()) }
    }

    @Test
    fun onePeriodBetweenProbes_andNoneOnceTheCollectorIsGone() = runTest {
        every { descriptors.getByUrl(URL) } returns pending()
        every { probe.status(any()) } returns 404
        val job = launch { useCase(this@runTest).invoke(URL).collect {} }

        runCurrent()
        verify(exactly = 1) { probe.status(any()) }
        advanceTimeBy(PERIOD_MS - 1)
        verify(exactly = 1) { probe.status(any()) }
        advanceTimeBy(1)
        runCurrent()
        verify(exactly = 2) { probe.status(any()) }

        job.cancel()
        advanceTimeBy(PERIOD_MS * 4)
        verify(exactly = 2) { probe.status(any()) }
        verify(exactly = 0) { descriptors.clearPending(any()) }
    }

    @Test
    fun noRelayEndpoint_expires() = runTest {
        every { descriptors.getByUrl(URL) } returns pending(endpoints = listOf(TUNNEL))

        val states = useCase(this).invoke(URL).toList()

        assertEquals(listOf(BroadcastStartState.Expired), states)
        verify(exactly = 0) { probe.status(any()) }
    }

    @Test
    fun aDescriptorWithoutPendingOrNoDescriptor_hasNothingToWaitOn() = runTest {
        every { descriptors.getByUrl(URL) } returns pending().copy(pending = null)
        assertEquals(listOf(BroadcastStartState.Expired), useCase(this).invoke(URL).toList())

        every { descriptors.getByUrl(URL) } returns null
        assertEquals(listOf(BroadcastStartState.Expired), useCase(this).invoke(URL).toList())

        verify(exactly = 0) { probe.status(any()) }
        verify(exactly = 0) { descriptors.clearPending(any()) }
    }

    private val waiting = BroadcastStartState.Waiting(UNTIL_MS)

    private fun useCase(scope: TestScope, startMs: Long = START_MS): WatchBroadcastStartUseCase {
        val scheduler = scope.testScheduler
        return WatchBroadcastStartUseCase(
            probe = probe,
            descriptors = descriptors,
            nowMs = { startMs + scheduler.currentTime },
            ioDispatcher = StandardTestDispatcher(scheduler),
        )
    }

    private fun pending(endpoints: List<BroadcastEndpointDto> = listOf(RELAY, TUNNEL)) = BroadcastDescriptorDto(
        url = URL,
        mode = "AUDIO_ONLY",
        isLive = true,
        endpoints = endpoints,
        pending = BroadcastPendingDto(UNTIL),
    )

    private companion object {
        const val GROUP_KEY = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
        const val URL = "https://exchange.example.org:8443/v2/b/AbCdEfGh12/stream"
        const val UNTIL = "2026-11-01T18:00:00Z"
        val UNTIL_MS: Long = Instant.parse(UNTIL).toEpochMilli()
        val START_MS: Long = UNTIL_MS - 3_600_000L
        const val PERIOD_MS = WatchBroadcastStartUseCase.PROBE_PERIOD_MS
        val RELAY = BroadcastEndpointDto(
            url = URL,
            transport = "RELAY",
            seal = BroadcastSealDto(key = GROUP_KEY),
            certFingerprint = "SHA256:47DEQpj8HBSa+/TImW+5JCeuQeRkm5NMpJWZG3hSuFU",
        )
        val TUNNEL = BroadcastEndpointDto(
            url = "fmsx://exchange.example.org:8443/b/AbCdEfGh12/http",
            transport = "TUNNEL",
            inner = "http://192.0.2.1:8080/stream",
            seal = BroadcastSealDto(pin = "SHA256:pin"),
        )
    }
}
