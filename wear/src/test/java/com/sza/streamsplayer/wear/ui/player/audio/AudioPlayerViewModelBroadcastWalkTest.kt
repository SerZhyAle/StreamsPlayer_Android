package com.sza.streamsplayer.wear.ui.player.audio

import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorDto
import com.sza.streamsplayer.data.exchange.BroadcastEndpointResolver
import com.sza.streamsplayer.domain.player.AfterEndAnswer
import com.sza.streamsplayer.wear.data.exchange.WearBroadcastPlaybackResolver
import com.sza.streamsplayer.wear.data.network.FakeWearNetworkChannelMonitor
import com.sza.streamsplayer.wear.domain.model.SOURCE_ID_STREAM
import com.sza.streamsplayer.wear.domain.model.WearMediaFile
import com.sza.streamsplayer.wear.domain.model.WearNetworkChannel
import com.sza.streamsplayer.wear.domain.model.WearNetworkChannelKind
import com.sza.streamsplayer.wear.domain.playback.WearBackgroundSessionState
import com.sza.streamsplayer.wear.domain.playback.WearStreamFailure
import com.sza.streamsplayer.wear.domain.repository.PlaybackSetManager
import com.sza.streamsplayer.wear.domain.repository.SelectedMediaManager
import com.sza.streamsplayer.wear.domain.repository.WearPreferencesRepository
import com.sza.streamsplayer.wear.ui.player.helpers.StreamPlaybackSessionFactory
import com.sza.streamsplayer.wear.ui.player.helpers.StreamPlaybackSessionManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.slot
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.io.IOException

/**
 * S4610: a broadcast that stops answering on one endpoint plays on the next one, and a changed network resolves it
 * from the top (contract LIVE-BROADCAST 12, DEVICE-EXCHANGE 7.7).
 *
 * STRMOB-0175: the donor's cases over this product's walk. The donor moves a route object through its own walk use
 * case; here the view model asks [WearBroadcastPlaybackResolver] for the candidate after the one that failed, so the
 * resolver is the mock and the endpoint index is the argument the cases check. The last case is this product's own:
 * the donor states the same rule in its walk manager's reconnect predicate.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AudioPlayerViewModelBroadcastWalkTest {

    private val dispatcher = StandardTestDispatcher()
    private val storedDescriptor = BroadcastDescriptorDto(url = CHANNEL_URL, mode = "AUDIO_ONLY")
    private val lan = playback(LAN_URL, "HTTP", 0)
    private val relay = playback(RELAY_URL, "RELAY", 1)
    private val selectedMediaManager = SelectedMediaManager()
    private val network = FakeWearNetworkChannelMonitor(channel(WearNetworkChannelKind.WIFI))
    private val resolver: WearBroadcastPlaybackResolver = mockk {
        every { networkChanges } returns network.channel
        coEvery { descriptor(CHANNEL_URL) } returns storedDescriptor
        coEvery { resolve(storedDescriptor, 0, CHANNEL_URL) } returns lan
        coEvery { afterEnd(storedDescriptor) } returns AfterEndAnswer.NO_ANSWER
    }
    private val listener = slot<Player.Listener>()
    private val exoPlayer: ExoPlayer = mockk(relaxed = true) {
        every { addListener(capture(listener)) } just runs
    }
    private val session: StreamPlaybackSessionManager = mockk(relaxed = true) {
        every { prepare(any()) } returns true
    }
    private val sessionFactory: StreamPlaybackSessionFactory = mockk {
        every { create(any(), any()) } returns session
    }
    private val preferencesRepository: WearPreferencesRepository = mockk(relaxed = true) {
        every { backgroundPlaybackEnabled } returns flowOf(false)
        every { isShuffleEnabled } returns flowOf(false)
    }
    private val context: Context = mockk(relaxed = true)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        mockkStatic(Uri::class)
        every { Uri.parse(any()) } returns mockk(relaxed = true)
        selectedMediaManager.selectFile(
            file = WearMediaFile(
                id = FILE_ID,
                name = "Mic",
                uri = mockk(relaxed = true),
                mimeType = "audio/*",
                size = 0L,
                dateModified = 0L,
            ),
            isNetworkSource = true,
            streamUri = CHANNEL_URL,
            sourceId = SOURCE_ID_STREAM,
            isDirectStream = true,
        )
    }

    @After
    fun tearDown() {
        unmockkStatic(Uri::class)
        Dispatchers.resetMain()
    }

    @Test
    fun `a failed LAN endpoint moves the player to the relay`() = runTest(dispatcher) {
        coEvery { resolver.resolve(storedDescriptor, 1, CHANNEL_URL) } returns relay
        val viewModel = obtain(ViewModelStore())
        advanceUntilIdle()

        listener.captured.onPlayerError(networkError())
        advanceUntilIdle()

        coVerify(exactly = 1) { resolver.resolve(storedDescriptor, 1, CHANNEL_URL) }
        verify { Uri.parse(RELAY_URL) }
        assertNull(viewModel.uiState.value.streamFailure)
    }

    @Test
    fun `an exhausted walk shows the failure screen`() = runTest(dispatcher) {
        coEvery { resolver.resolve(storedDescriptor, 1, CHANNEL_URL) } returns null
        val viewModel = obtain(ViewModelStore())
        advanceUntilIdle()

        listener.captured.onPlayerError(networkError())
        advanceUntilIdle()

        assertEquals(WearStreamFailure.FAILED, viewModel.uiState.value.streamFailure)
    }

    // LIVE-BROADCAST item T with DEVICE-EXCHANGE item DY: the one reconnect refused (a tunnel `ended`, a relay 410)
    // turns the exhausted walk into the producer gone.
    @Test
    fun `an exhausted walk whose one reconnect is refused shows the ended screen`() = runTest(dispatcher) {
        coEvery { resolver.resolve(storedDescriptor, 1, CHANNEL_URL) } returns null
        coEvery { resolver.afterEnd(storedDescriptor) } returns AfterEndAnswer.ENDED
        val viewModel = obtain(ViewModelStore())
        advanceUntilIdle()

        listener.captured.onPlayerError(networkError())
        advanceUntilIdle()

        assertEquals(WearStreamFailure.ENDED, viewModel.uiState.value.streamFailure)
    }

    @Test
    fun `a screen in the background shows the failure without walking`() = runTest(dispatcher) {
        val viewModel = obtain(ViewModelStore())
        advanceUntilIdle()

        viewModel.onHostStopped()
        listener.captured.onPlayerError(networkError())
        advanceUntilIdle()

        coVerify(exactly = 0) { resolver.resolve(any(), 1, any()) }
        assertEquals(WearStreamFailure.FAILED, viewModel.uiState.value.streamFailure)
    }

    @Test
    fun `a change from Wi-Fi to LTE resolves the playing broadcast from the top`() = runTest(dispatcher) {
        every { exoPlayer.playWhenReady } returns true
        obtain(ViewModelStore())
        advanceUntilIdle()

        network.set(WearNetworkChannel.NONE)
        advanceUntilIdle()
        network.set(channel(WearNetworkChannelKind.CELLULAR))
        advanceUntilIdle()

        // The first open and the reconnect, both at the top of the list.
        coVerify(exactly = 2) { resolver.resolve(storedDescriptor, 0, CHANNEL_URL) }
    }

    @Test
    fun `a link lost and found again on the same kind reloads nothing`() = runTest(dispatcher) {
        every { exoPlayer.playWhenReady } returns true
        obtain(ViewModelStore())
        advanceUntilIdle()

        network.set(WearNetworkChannel.NONE)
        advanceUntilIdle()
        network.set(channel(WearNetworkChannelKind.WIFI))
        advanceUntilIdle()

        coVerify(exactly = 1) { resolver.resolve(storedDescriptor, 0, CHANNEL_URL) }
    }

    @Test
    fun `a paused broadcast is not resolved again when the network changes`() = runTest(dispatcher) {
        every { exoPlayer.playWhenReady } returns false
        obtain(ViewModelStore())
        advanceUntilIdle()

        network.set(channel(WearNetworkChannelKind.CELLULAR))
        advanceUntilIdle()

        coVerify(exactly = 1) { resolver.resolve(storedDescriptor, 0, CHANNEL_URL) }
    }

    private fun networkError() = PlaybackException(
        "lost",
        IOException("timeout"),
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    )

    private fun channel(kind: WearNetworkChannelKind) = WearNetworkChannel(
        kind = kind,
        downstreamKbps = null,
        upstreamKbps = null,
        isMetered = false,
        isValidated = true,
    )

    private fun playback(url: String, transport: String, index: Int) = BroadcastEndpointResolver.ResolvedPlayback(
        playUrl = url,
        transport = transport,
        mode = "AUDIO_ONLY",
        targetLatencyMs = 2000L,
        isRtspTcp = false,
        candidateIndex = index,
    )

    private fun CoroutineScope.obtain(store: ViewModelStore): AudioPlayerViewModel {
        val applicationScope = this
        val factory = viewModelFactory {
            initializer {
                AudioPlayerViewModel(
                    selectedMediaManager = selectedMediaManager,
                    playbackSetManager = PlaybackSetManager(),
                    exoPlayer = exoPlayer,
                    publishPlaybackStateUseCase = mockk(relaxed = true),
                    context = context,
                    toggleStreamPinUseCase = mockk(relaxed = true),
                    preferencesRepository = preferencesRepository,
                    streamPlaybackSessionFactory = sessionFactory,
                    nowPlayingRepository = mockk(relaxed = true),
                    backgroundSessionState = WearBackgroundSessionState(),
                    applicationScope = applicationScope,
                    broadcastResolver = resolver,
                    savedStateHandle = SavedStateHandle(mapOf("fileId" to FILE_ID)),
                )
            }
        }
        return ViewModelProvider(store, factory)[AudioPlayerViewModel::class.java]
    }

    private companion object {
        const val FILE_ID = 42L
        const val CHANNEL_URL = "https://relay.example/v2/b/b1/stream"
        const val LAN_URL = "http://10.0.0.2:8080/"
        const val RELAY_URL = "http://127.0.0.1:4000/v2/b/b1/stream"
    }
}
