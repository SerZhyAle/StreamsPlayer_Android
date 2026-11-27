package com.sza.streamsplayer.data.repository

import androidx.test.core.app.ApplicationProvider
import com.sza.streamsplayer.domain.model.StreamResumeState
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// S0128: FastMediaSorter has no test of StreamResumeStateRepositoryImpl, so this file is new, not a port.
// It runs only in the release sweep (Gradle unit suites); it is not run between releases.
@RunWith(RobolectricTestRunner::class)
class StreamResumeStateRepositoryImplTest {

    private val repository = StreamResumeStateRepositoryImpl(ApplicationProvider.getApplicationContext())

    @Test
    fun `get returns null before any save`() = runTest {
        assertNull(repository.get())
    }

    @Test
    fun `save then get round-trips every field`() = runTest {
        val state = StreamResumeState(
            url = "https://example.com/radio.mp3",
            title = "Example FM",
            mediaKind = "AUDIO",
            wasPlaying = true,
            savedAt = 1_700_000_000_000L,
        )
        repository.save(state)
        assertEquals(state, repository.get())
    }

    @Test
    fun `clear removes the slot`() = runTest {
        repository.save(StreamResumeState("https://example.com/a", "A", "AUDIO", true, 1L))
        repository.clear()
        assertNull(repository.get())
    }
}
