package com.sza.streamsplayer.ui.player.helpers

import com.sza.streamsplayer.domain.model.StreamTrackLanguage
import com.sza.streamsplayer.domain.usecase.streams.StreamTrackPreferenceUseCase

/**
 * STRMOB-0206: resolves effective audio and subtitle track preferences for stream playback.
 *
 * Precedence: per-channel preference ([StreamTrackPreferenceUseCase.TrackPreference]) ->
 * global stream defaults ([StreamTrackLanguage] from AppSettings) -> active app language.
 */
object StreamTrackSelectionResolver {

    data class ResolvedSelection(
        val preferredAudioLanguage: String,
        val subtitlesDisabled: Boolean,
        val preferredSubtitleLanguage: String?,
        val explicitSubtitlesRequested: Boolean,
    )

    fun resolve(
        channelPreference: StreamTrackPreferenceUseCase.TrackPreference?,
        defaultAudioLanguage: StreamTrackLanguage,
        defaultSubtitleLanguage: StreamTrackLanguage,
        appLanguage: String,
    ): ResolvedSelection {
        val audio = channelPreference?.audioLang
            ?: defaultAudioLanguage.isoCodeOrNull()
            ?: appLanguage

        if (channelPreference?.subtitlesEnabled == false) {
            return ResolvedSelection(
                preferredAudioLanguage = audio,
                subtitlesDisabled = true,
                preferredSubtitleLanguage = null,
                explicitSubtitlesRequested = false,
            )
        }

        val subtitle = channelPreference?.subtitleLang
            ?: defaultSubtitleLanguage.isoCodeOrNull()
            ?: appLanguage
        val explicitSubtitles = channelPreference?.subtitlesEnabled == true ||
            channelPreference?.subtitleLang != null ||
            defaultSubtitleLanguage.isoCodeOrNull() != null

        return ResolvedSelection(
            preferredAudioLanguage = audio,
            subtitlesDisabled = false,
            preferredSubtitleLanguage = subtitle,
            explicitSubtitlesRequested = explicitSubtitles,
        )
    }
}
