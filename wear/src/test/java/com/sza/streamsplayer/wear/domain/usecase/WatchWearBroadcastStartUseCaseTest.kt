package com.sza.streamsplayer.wear.domain.usecase

import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorDto
import com.sza.streamsplayer.data.broadcast.BroadcastEndpointDto
import com.sza.streamsplayer.data.broadcast.BroadcastPendingDto
import com.sza.streamsplayer.data.exchange.RelayStatusProbe
import com.sza.streamsplayer.wear.data.exchange.WearBroadcastDescriptorStore
import com.sza.streamsplayer.wear.domain.model.WearBroadcastStartState
import io.mockk.coEvery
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
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException
import java.time.Instant

/** S4692, LIVE-BROADCAST item S: the watch waits for a pending link's start, and only while somebody looks. */
@OptIn(ExperimentalCoroutinesApi::class)
class WatchWearBroadcastStartUseCaseTest {

    private val descriptors: WearBroadcastDescriptorStore = mockk()
    private val probe: RelayStatusProbe = mockk()

    @Test
    fun `waiting turns into started when the relay answers 200`() = runTest {
        coEvery { descriptors.get(URL) } returns PENDING
        every { probe.status(any()) } returnsMany listOf(404, 503, 200)

        val states = useCase(this).invoke(URL).toList()

        assertEquals(
            listOf(waiting, waiting, WearBroadcastStartState.Started),
            states,
        )
        verify(exactly = 3) { probe.status(any()) }
    }

    @Test
    fun `a protected relay answering 401 has started`() = runTest {
        coEvery { descriptors.get(URL) } returns PENDING
        every { probe.status(any()) } returns 401

        assertEquals(listOf(WearBroadcastStartState.Started), useCase(this).invoke(URL).toList())
    }

    @Test
    fun `waiting ends expired at until with no probe after it`() = runTest {
        coEvery { descriptors.get(URL) } returns PENDING
        every { probe.status(any()) } returns 404

        val states = useCase(this, startMs = UNTIL_MS - PERIOD_MS - 1).invoke(URL).toList()

        assertEquals(listOf(waiting, waiting, WearBroadcastStartState.Expired), states)
        verify(exactly = 2) { probe.status(any()) }
    }

    @Test
    fun `one probe per period and none once the collector is gone`() = runTest {
        coEvery { descriptors.get(URL) } returns PENDING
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
    }

    @Test
    fun `a descriptor without pending has nothing to wait on`() = runTest {
        coEvery { descriptors.get(URL) } returns PENDING.copy(pending = null)

        assertEquals(listOf(WearBroadcastStartState.Expired), useCase(this).invoke(URL).toList())
        assertNull(useCase(this).pendingUntilMs(URL))
        verify(exactly = 0) { probe.status(any()) }
    }

    @Test
    fun `a channel with no stored descriptor has nothing to wait on`() = runTest {
        coEvery { descriptors.get(URL) } returns null

        assertEquals(listOf(WearBroadcastStartState.Expired), useCase(this).invoke(URL).toList())
        verify(exactly = 0) { probe.status(any()) }
    }

    @Test
    fun `a stored descriptor that no longer opens has nothing to wait on`() = runTest {
        coEvery { descriptors.get(URL) } throws IOException("Stored watch broadcast is unavailable")

        assertEquals(listOf(WearBroadcastStartState.Expired), useCase(this).invoke(URL).toList())
        assertNull(useCase(this).pendingUntilMs(URL))
        verify(exactly = 0) { probe.status(any()) }
    }

    @Test
    fun `a pending descriptor with no relay has nothing to wait on`() = runTest {
        coEvery { descriptors.get(URL) } returns PENDING.copy(endpoints = listOf(TUNNEL))

        assertEquals(listOf(WearBroadcastStartState.Expired), useCase(this).invoke(URL).toList())
        assertEquals(UNTIL_MS, useCase(this).pendingUntilMs(URL))
        verify(exactly = 0) { probe.status(any()) }
    }

    private val waiting = WearBroadcastStartState.Waiting(UNTIL_MS)

    private fun useCase(scope: TestScope, startMs: Long = START_MS): WatchWearBroadcastStartUseCase {
        val scheduler = scope.testScheduler
        return WatchWearBroadcastStartUseCase(
            descriptors = descriptors,
            probe = probe,
            nowMs = { startMs + scheduler.currentTime },
            ioDispatcher = StandardTestDispatcher(scheduler),
        )
    }

    private companion object {
        const val URL = "https://ex.example/v2/b/b1/stream"
        const val UNTIL = "2026-11-01T18:00:00Z"
        val UNTIL_MS: Long = Instant.parse(UNTIL).toEpochMilli()
        val START_MS: Long = UNTIL_MS - 3_600_000L
        const val PERIOD_MS = WatchWearBroadcastStartUseCase.PROBE_PERIOD_MS
        val RELAY = BroadcastEndpointDto(url = "https://ex.example:7443/v2/b/b1/stream", transport = "RELAY")
        val TUNNEL = BroadcastEndpointDto(
            url = "fmsx://ex.example:7443/b/b1/http",
            transport = "TUNNEL",
            inner = "http://192.0.2.1:8080/stream",
        )
        val PENDING = BroadcastDescriptorDto(
            url = URL,
            mode = "AUDIO_ONLY",
            endpoints = listOf(RELAY),
            pending = BroadcastPendingDto(UNTIL),
        )
    }
}
