package com.sza.streamsplayer.ui.streams

import com.sza.streamsplayer.data.repository.settings.StreamsSessionStore
import com.sza.streamsplayer.domain.model.AppSettings
import com.sza.streamsplayer.domain.model.DisplayMode
import com.sza.streamsplayer.domain.repository.SettingsRepository
import com.sza.streamsplayer.domain.usecase.streams.ObserveRecentlyPlayedStreamsUseCase
import com.sza.streamsplayer.domain.usecase.streams.ObserveStreamCollectionsUseCase
import com.sza.streamsplayer.domain.usecase.streams.ObserveStreamPlayOutcomesUseCase
import com.sza.streamsplayer.domain.usecase.streams.ObserveStreamSourcesUseCase
import com.sza.streamsplayer.testing.MainDispatcherRule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * S1154: the reversible VIDEO-filter -> GRID auto-switch in [StreamsViewModel].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StreamsViewModelAutoGridTest {

    @get:Rule
    val dispatcherRule = MainDispatcherRule()

    private fun viewModel(sessionStore: StreamsSessionStore = mockk(relaxed = true)): StreamsViewModel {
        val observeStreamSources = mockk<ObserveStreamSourcesUseCase>()
        every { observeStreamSources() } returns flowOf(emptyList())
        val settingsRepository = mockk<SettingsRepository>()
        every { settingsRepository.getSettings() } returns flowOf(AppSettings())
        val observeStreamPlayOutcomes = mockk<ObserveStreamPlayOutcomesUseCase>()
        every { observeStreamPlayOutcomes() } returns flowOf(emptyMap())
        val observeStreamCollections = mockk<ObserveStreamCollectionsUseCase>()
        every { observeStreamCollections() } returns flowOf(emptyList())
        val observeRecentlyPlayed = mockk<ObserveRecentlyPlayedStreamsUseCase>()
        every { observeRecentlyPlayed() } returns flowOf(emptyList())
        return StreamsViewModel(
            observeStreamSources = observeStreamSources,
            addStreamSource = mockk(relaxed = true),
            updateStreamSource = mockk(relaxed = true),
            importStreamPlaylist = mockk(relaxed = true),
            importStreamCatalog = mockk(relaxed = true),
            pinStreamSource = mockk(relaxed = true),
            unpinStreamSource = mockk(relaxed = true),
            reorderPinnedStream = mockk(relaxed = true),
            removeStreamSource = mockk(relaxed = true),
            clearDownloadedStreams = mockk(relaxed = true),
            recordStreamPlayOutcome = mockk(relaxed = true),
            observeStreamPlayOutcomes = observeStreamPlayOutcomes,
            getStreamSourceByUrl = mockk(relaxed = true),
            observeStreamCollections = observeStreamCollections,
            observeRecentlyPlayedStreams = observeRecentlyPlayed,
            clearRecentlyPlayedStreams = mockk(relaxed = true),
            sessionStore = sessionStore,
            settingsRepository = settingsRepository,
            applicationScope = CoroutineScope(dispatcherRule.testDispatcher),
        )
    }

    private val video = StreamsViewModel.MediaKindFilter.VIDEO
    private val all = StreamsViewModel.MediaKindFilter.ALL

    @Test
    fun `filter to VIDEO while in LIST switches to GRID`() = runTest(dispatcherRule.testDispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals(DisplayMode.LIST, vm.state.value.displayMode)

        vm.onFilter(mediaKind = video)
        advanceUntilIdle()

        assertEquals(DisplayMode.GRID, vm.state.value.displayMode)
    }

    @Test
    fun `leaving VIDEO restores the pre-video LIST mode`() = runTest(dispatcherRule.testDispatcher) {
        val vm = viewModel()
        advanceUntilIdle()

        vm.onFilter(mediaKind = video)
        advanceUntilIdle()
        vm.onFilter(mediaKind = all)
        advanceUntilIdle()

        assertEquals(DisplayMode.LIST, vm.state.value.displayMode)
    }

    @Test
    fun `a manual LIST toggle while VIDEO is active survives leaving the filter`() =
        runTest(dispatcherRule.testDispatcher) {
            val vm = viewModel()
            advanceUntilIdle()

            vm.onFilter(mediaKind = video)
            advanceUntilIdle()
            assertEquals(DisplayMode.GRID, vm.state.value.displayMode)

            vm.onToggleDisplayMode()
            advanceUntilIdle()
            assertEquals(DisplayMode.LIST, vm.state.value.displayMode)

            vm.onFilter(mediaKind = all)
            advanceUntilIdle()
            assertEquals(DisplayMode.LIST, vm.state.value.displayMode)
        }

    @Test
    fun `entering VIDEO while already GRID leaves GRID and restores GRID on leaving`() =
        runTest(dispatcherRule.testDispatcher) {
            val vm = viewModel()
            advanceUntilIdle()

            vm.onToggleDisplayMode()
            advanceUntilIdle()
            assertEquals(DisplayMode.GRID, vm.state.value.displayMode)

            vm.onFilter(mediaKind = video)
            advanceUntilIdle()
            assertEquals(DisplayMode.GRID, vm.state.value.displayMode)

            vm.onFilter(mediaKind = all)
            advanceUntilIdle()
            assertEquals(DisplayMode.GRID, vm.state.value.displayMode)
        }

    @Test
    fun `typing before the session read completes keeps the restored filter and writes nothing`() =
        runTest(dispatcherRule.testDispatcher) {
            val readGate = CompletableDeferred<Unit>()
            val saved = StreamsSessionStore.Session(
                lastCatalogRefreshAt = 0L,
                lastSort = StreamsViewModel.SortMode.COUNTRY.name,
                lastMediaFilter = StreamsViewModel.MediaKindFilter.AUDIO.name,
                lastCategory = "news",
                lastTopic = null,
                lastLanguage = null,
                lastCountry = null,
                lastPinnedOnly = true,
                lastDisplayMode = null,
                lastScrollPosition = null,
            )
            val sessionStore = mockk<StreamsSessionStore>(relaxed = true)
            coEvery { sessionStore.read() } coAnswers {
                readGate.await()
                saved
            }
            val vm = viewModel(sessionStore)
            advanceUntilIdle()

            vm.onQueryChanged("b")
            vm.onQueryChanged("bb")
            vm.onQueryChanged("bbc")
            advanceUntilIdle()
            readGate.complete(Unit)
            advanceUntilIdle()

            val filter = vm.state.value.filter
            assertEquals(StreamsViewModel.SortMode.COUNTRY, filter.sort)
            assertEquals(StreamsViewModel.MediaKindFilter.AUDIO, filter.mediaKind)
            assertEquals("news", filter.category)
            assertEquals(true, filter.pinnedOnly)
            assertEquals("bbc", filter.query)
            coVerify(exactly = 0) {
                sessionStore.writeFilterState(any(), any(), any(), any(), any(), any(), any())
            }
        }
}
