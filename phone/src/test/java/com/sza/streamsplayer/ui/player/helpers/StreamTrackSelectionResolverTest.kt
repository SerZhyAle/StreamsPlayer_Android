package com.sza.streamsplayer.ui.player.helpers

import com.sza.streamsplayer.domain.model.StreamTrackLanguage
import com.sza.streamsplayer.domain.usecase.streams.StreamTrackPreferenceUseCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * STRMOB-0206: verifies precedence of per-channel track preferences over global stream defaults
 * and active app language fallback.
 */
class StreamTrackSelectionResolverTest {

    @Test
    fun `falls back to app language when channel and global settings are default`() {
        val resolved = StreamTrackSelectionResolver.resolve(
            channelPreference = null,
            defaultAudioLanguage = StreamTrackLanguage.DEFAULT,
            defaultSubtitleLanguage = StreamTrackLanguage.DEFAULT,
            appLanguage = "uk",
        )

        assertEquals("uk", resolved.preferredAudioLanguage)
        assertFalse(resolved.subtitlesDisabled)
        assertEquals("uk", resolved.preferredSubtitleLanguage)
        assertFalse(resolved.explicitSubtitlesRequested)
    }

    @Test
    fun `applies global stream audio and subtitle defaults when channel has no override`() {
        val resolved = StreamTrackSelectionResolver.resolve(
            channelPreference = null,
            defaultAudioLanguage = StreamTrackLanguage.ENGLISH,
            defaultSubtitleLanguage = StreamTrackLanguage.RUSSIAN,
            appLanguage = "uk",
        )

        assertEquals("en", resolved.preferredAudioLanguage)
        assertFalse(resolved.subtitlesDisabled)
        assertEquals("ru", resolved.preferredSubtitleLanguage)
        assertTrue(resolved.explicitSubtitlesRequested)
    }

    @Test
    fun `per-channel audio and subtitle overrides win over global defaults`() {
        val channel = StreamTrackPreferenceUseCase.TrackPreference(
            audioLang = "uk",
            subtitleLang = "en",
            subtitlesEnabled = true,
        )

        val resolved = StreamTrackSelectionResolver.resolve(
            channelPreference = channel,
            defaultAudioLanguage = StreamTrackLanguage.RUSSIAN,
            defaultSubtitleLanguage = StreamTrackLanguage.RUSSIAN,
            appLanguage = "ru",
        )

        assertEquals("uk", resolved.preferredAudioLanguage)
        assertFalse(resolved.subtitlesDisabled)
        assertEquals("en", resolved.preferredSubtitleLanguage)
        assertTrue(resolved.explicitSubtitlesRequested)
    }

    @Test
    fun `per-channel subtitles off disables text tracks even when global subtitle language is set`() {
        val channel = StreamTrackPreferenceUseCase.TrackPreference(
            audioLang = null,
            subtitleLang = null,
            subtitlesEnabled = false,
        )

        val resolved = StreamTrackSelectionResolver.resolve(
            channelPreference = channel,
            defaultAudioLanguage = StreamTrackLanguage.ENGLISH,
            defaultSubtitleLanguage = StreamTrackLanguage.UKRAINIAN,
            appLanguage = "ru",
        )

        assertEquals("en", resolved.preferredAudioLanguage)
        assertTrue(resolved.subtitlesDisabled)
        assertNull(resolved.preferredSubtitleLanguage)
        assertFalse(resolved.explicitSubtitlesRequested)
    }

    @Test
    fun `per-channel subtitles on with default language inherits global subtitle default`() {
        val channel = StreamTrackPreferenceUseCase.TrackPreference(
            audioLang = null,
            subtitleLang = null,
            subtitlesEnabled = true,
        )

        val resolved = StreamTrackSelectionResolver.resolve(
            channelPreference = channel,
            defaultAudioLanguage = StreamTrackLanguage.DEFAULT,
            defaultSubtitleLanguage = StreamTrackLanguage.ENGLISH,
            appLanguage = "ru",
        )

        assertEquals("ru", resolved.preferredAudioLanguage)
        assertFalse(resolved.subtitlesDisabled)
        assertEquals("en", resolved.preferredSubtitleLanguage)
        assertTrue(resolved.explicitSubtitlesRequested)
    }
}
