package com.sza.streamsplayer.domain.model

const val DEFAULT_BROADCAST_STREAM_TITLE = "Phone Stream"
const val LEGACY_BROADCAST_STREAM_TITLE = "Phone Audio Stream"

/**
 * Lightweight application settings for StreamsPlayer.
 */
data class AppSettings(
    val broadcast: BroadcastSettings = BroadcastSettings(),
    val enableWearCompanion: Boolean = false,
    val enableBroadcasting: Boolean = true,
    val dimClockOverlayEnabled: Boolean = false,
    val hideSystemUiInFullscreen: Boolean = true,
    // S0068: how the catalog screen keeps the channel list current (Settings > General).
    val streamsCatalogRefreshPolicy: StreamsCatalogRefreshPolicy = StreamsCatalogRefreshPolicy.DEFAULT,
    // S0106: a radio channel opens the audio visualizer screen as well as the radio bar (Settings > General). Off by
    // default, as FastMediaSorter's streamsVisualizeAsMusic.
    val visualizeAudioAsMusic: Boolean = false,
    // S0132: Picture-in-Picture in the player (Settings > General). On by default, as before the switch existed; off, the
    // player opens no window and its button is hidden. The name and the default are FastMediaSorter's enablePictureInPicture.
    val enablePictureInPicture: Boolean = true,
    // S0141: the order and the media kind the channel list opens with when the person has not chosen another yet
    // (Settings > General). The names and defaults are FastMediaSorter's streamsDefaultSort and streamsDefaultMediaFilter.
    val streamsDefaultSort: StreamDefaultSort = StreamDefaultSort.DEFAULT,
    val streamsDefaultMediaFilter: StreamMediaTypeFilter = StreamMediaTypeFilter.DEFAULT,
    // STRMOB-0206: global default audio and subtitle track languages and resilient buffering toggle
    // (Settings > General). Names and defaults match FastMediaSorter's StreamsSettingsStore.
    val streamsDefaultAudioLanguage: StreamTrackLanguage = StreamTrackLanguage.DEFAULT,
    val streamsDefaultSubtitleLanguage: StreamTrackLanguage = StreamTrackLanguage.DEFAULT,
    val streamsSmartBuffering: Boolean = false,
)

