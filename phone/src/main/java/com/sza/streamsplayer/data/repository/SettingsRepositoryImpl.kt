package com.sza.streamsplayer.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.sza.streamsplayer.core.playback.RadioStreamBufferConfig
import com.sza.streamsplayer.data.repository.settings.BroadcastSettingsStore
import com.sza.streamsplayer.domain.model.AppSettings
import com.sza.streamsplayer.domain.model.StreamDefaultSort
import com.sza.streamsplayer.domain.model.StreamMediaTypeFilter
import com.sza.streamsplayer.domain.model.StreamTrackLanguage
import com.sza.streamsplayer.domain.model.StreamsCatalogRefreshPolicy
import com.sza.streamsplayer.domain.repository.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SettingsRepositoryImpl @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val dataStore: DataStore<Preferences>
) : SettingsRepository {

    private val settingsUpdateMutex = Mutex()
    private val transformMutex = Mutex()

    companion object {
        private val KEY_ENABLE_WEAR_COMPANION = booleanPreferencesKey("enable_wear_companion")
        private val KEY_DIM_CLOCK_OVERLAY_ENABLED = booleanPreferencesKey("dim_clock_overlay_enabled")
        private val KEY_CATALOG_REFRESH_POLICY = stringPreferencesKey("streams_catalog_refresh_policy")
        private val KEY_VISUALIZE_AUDIO_AS_MUSIC = booleanPreferencesKey("streams_visualize_audio_as_music")
        private val KEY_ENABLE_PICTURE_IN_PICTURE = booleanPreferencesKey("enable_picture_in_picture")
        private val KEY_DEFAULT_SORT = stringPreferencesKey("streams_default_sort")
        private val KEY_DEFAULT_MEDIA_FILTER = stringPreferencesKey("streams_default_media_filter")
        private val KEY_DEFAULT_AUDIO_LANGUAGE = stringPreferencesKey("streams_default_audio_language")
        private val KEY_DEFAULT_SUBTITLE_LANGUAGE = stringPreferencesKey("streams_default_subtitle_language")
        private val KEY_SMART_BUFFERING = booleanPreferencesKey("streams_smart_buffering")
    }

    override fun getSettings(): Flow<AppSettings> =
        dataStore.data
            .catch { exception ->
                if (exception is IOException) {
                    Timber.e(exception, "Error reading preferences")
                    emit(emptyPreferences())
                } else {
                    throw exception
                }
            }
            .map { preferences ->
                val broadcastValues = BroadcastSettingsStore.read(preferences, context)
                AppSettings(
                    broadcast = broadcastValues.broadcast,
                    enableWearCompanion = preferences[KEY_ENABLE_WEAR_COMPANION] ?: false,
                    enableBroadcasting = broadcastValues.enableBroadcasting,
                    dimClockOverlayEnabled = preferences[KEY_DIM_CLOCK_OVERLAY_ENABLED] ?: false,
                    streamsCatalogRefreshPolicy = StreamsCatalogRefreshPolicy.fromName(preferences[KEY_CATALOG_REFRESH_POLICY]),
                    visualizeAudioAsMusic = preferences[KEY_VISUALIZE_AUDIO_AS_MUSIC] ?: false,
                    enablePictureInPicture = preferences[KEY_ENABLE_PICTURE_IN_PICTURE] ?: true,
                    streamsDefaultSort = StreamDefaultSort.fromName(preferences[KEY_DEFAULT_SORT]),
                    streamsDefaultMediaFilter = StreamMediaTypeFilter.fromName(preferences[KEY_DEFAULT_MEDIA_FILTER]),
                    streamsDefaultAudioLanguage = StreamTrackLanguage.fromName(preferences[KEY_DEFAULT_AUDIO_LANGUAGE]),
                    streamsDefaultSubtitleLanguage = StreamTrackLanguage.fromName(preferences[KEY_DEFAULT_SUBTITLE_LANGUAGE]),
                    streamsSmartBuffering = preferences[KEY_SMART_BUFFERING] ?: false,
                )
            }

    override suspend fun updateSettings(settings: AppSettings) {
        settingsUpdateMutex.withLock {
            dataStore.edit { preferences ->
                BroadcastSettingsStore.write(preferences, settings)
                preferences[KEY_ENABLE_WEAR_COMPANION] = settings.enableWearCompanion
                preferences[KEY_DIM_CLOCK_OVERLAY_ENABLED] = settings.dimClockOverlayEnabled
                preferences[KEY_CATALOG_REFRESH_POLICY] = settings.streamsCatalogRefreshPolicy.name
                preferences[KEY_VISUALIZE_AUDIO_AS_MUSIC] = settings.visualizeAudioAsMusic
                preferences[KEY_ENABLE_PICTURE_IN_PICTURE] = settings.enablePictureInPicture
                preferences[KEY_DEFAULT_SORT] = settings.streamsDefaultSort.name
                preferences[KEY_DEFAULT_MEDIA_FILTER] = settings.streamsDefaultMediaFilter.name
                preferences[KEY_DEFAULT_AUDIO_LANGUAGE] = settings.streamsDefaultAudioLanguage.name
                preferences[KEY_DEFAULT_SUBTITLE_LANGUAGE] = settings.streamsDefaultSubtitleLanguage.name
                preferences[KEY_SMART_BUFFERING] = settings.streamsSmartBuffering
            }
            RadioStreamBufferConfig.syncMirror(context, settings.streamsSmartBuffering)
        }
    }

    override suspend fun updateSettings(transform: suspend (AppSettings) -> AppSettings) {
        transformMutex.withLock {
            val current = getSettings().first()
            val updated = transform(current)
            updateSettings(updated)
        }
    }
}
