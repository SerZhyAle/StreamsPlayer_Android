package com.sza.streamsplayer.wear.domain.usecase

import android.net.Uri
import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorDto
import com.sza.streamsplayer.data.broadcast.BroadcastEndpointDto
import com.sza.streamsplayer.data.broadcast.BroadcastPendingDto
import com.sza.streamsplayer.data.exchange.RelayStatusProbe
import com.sza.streamsplayer.wear.data.exchange.WearBroadcastDescriptorStore
import com.sza.streamsplayer.wear.domain.model.WearStreamChannel
import com.sza.streamsplayer.wear.domain.repository.PlaybackSetManager
import com.sza.streamsplayer.wear.domain.repository.SelectedMediaManager
import com.sza.streamsplayer.wear.domain.repository.WearPreferencesRepository
import com.sza.streamsplayer.wear.domain.repository.WearStreamUsageRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant

/** S4692, LIVE-BROADCAST item S: one look at the relay decides between the waiting screen and the player. */
@OptIn(ExperimentalCoroutinesApi::class)
class PrepareWearStreamPlaybackWaitingTest {

    private val descriptors: WearBroadcastDescriptorStore = mockk()
    private val probe: RelayStatusProbe = mockk()
    private val selected = mockk<SelectedMediaManager>(relaxed = true)
    private val usage = mockk<WearStreamUsageRepository>(relaxed = true)

    // `Uri.parse` is an android.jar stub returning null under `isReturnDefaultValues`; the media file's uri is not.
    @Before
    fun stubUriParsing() {
        mockkStatic(Uri::class)
        every { Uri.parse(any()) } returns mockk(relaxed = true)
    }

    @After
    fun releaseUriStub() {
        unmockkStatic(Uri::class)
    }

    @Test
    fun `a pending link whose broadcast has not started waits and selects nothing`() = runTest {
        coEvery { descriptors.get(URL) } returns PENDING
        every { probe.status(any()) } returns 404

        val target = prepare(this).invoke(CHANNEL)

        assertTrue(target.waitingForStart)
        verify(exactly = 1) { probe.status(any()) }
        verify(exactly = 0) { selected.selectFile(any(), any(), any(), any(), any(), any()) }
        verify(exactly = 0) { usage.recordPlay(any()) }
    }

    @Test
    fun `a pending link whose broadcast is on air plays at once`() = runTest {
        coEvery { descriptors.get(URL) } returns PENDING
        every { probe.status(any()) } returns 200

        val target = prepare(this).invoke(CHANNEL)

        assertFalse(target.waitingForStart)
        assertEquals(URL.hashCode().toLong(), target.fileId)
        verify(exactly = 1) { selected.selectFile(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `a link past its until opens the waiting screen, which says it no longer works`() = runTest {
        coEvery { descriptors.get(URL) } returns PENDING

        val target = prepare(this, nowMs = UNTIL_MS).invoke(CHANNEL)

        assertTrue(target.waitingForStart)
        verify(exactly = 0) { probe.status(any()) }
    }

    @Test
    fun `a channel with no pending descriptor never asks the relay`() = runTest {
        coEvery { descriptors.get(URL) } returns PENDING.copy(pending = null)

        val target = prepare(this).invoke(CHANNEL)

        assertFalse(target.waitingForStart)
        verify(exactly = 0) { probe.status(any()) }
    }

    private fun prepare(scope: TestScope, nowMs: Long = UNTIL_MS - 3_600_000L) = PrepareWearStreamPlaybackUseCase(
        selectedMediaManager = selected,
        playbackSetManager = mockk<PlaybackSetManager>(relaxed = true),
        usageRepository = usage,
        preferencesRepository = mockk<WearPreferencesRepository>(relaxed = true),
        watchStart = WatchWearBroadcastStartUseCase(
            descriptors = descriptors,
            probe = probe,
            nowMs = { nowMs },
            ioDispatcher = StandardTestDispatcher(scope.testScheduler),
        ),
    )

    private companion object {
        const val URL = "https://ex.example/v2/b/b1/stream"
        const val UNTIL = "2026-11-01T18:00:00Z"
        val UNTIL_MS: Long = Instant.parse(UNTIL).toEpochMilli()
        val CHANNEL = WearStreamChannel(id = "c1", name = "Kitchen", url = URL, mediaKind = "AUDIO")
        val RELAY = BroadcastEndpointDto(url = "https://ex.example:7443/v2/b/b1/stream", transport = "RELAY")
        val PENDING = BroadcastDescriptorDto(
            url = URL,
            mode = "AUDIO_ONLY",
            endpoints = listOf(RELAY),
            pending = BroadcastPendingDto(UNTIL),
        )
    }
}
