package com.sza.streamsplayer.data.repository.settings

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * S0659: the last catalog-refresh timestamp of the catalog screen. This is ephemeral session memory, NOT a
 * user setting, so it lives in its own DataStore file ("streams_session") and is intentionally kept out of
 * the main settings DataStore / [com.sza.streamsplayer.domain.model.AppSettings] (research H concern).
 *
 * S4459: [Session.catalogInstalledStamp] is the publication stamp of the catalog archive the last import
 * installed, and [Session.catalogDismissedStamp] the stamp whose update offer the user closed; the update
 * banner is offered only for a published stamp that equals neither.
 *
 * S0659, S0697, S0699: the source's whole last-session filter is carried - sort, media kind, the category, topic,
 * language and country facets, pinned-only, display mode and the first-visible list position - so a process death
 * does not reset the catalog screen. S0068 left these keys out on the premise that nothing on this product's
 * catalog screen reads them; the screen reads every one (S0134, S0139), so the premise was false. The free-text
 * query is deliberately not stored (S1054).
 *
 * Persisted sort, media-filter and display-mode values are raw enum `.name` strings; the view model owns the
 * decode, so this store never depends on a view model or a domain enum.
 */
private val Context.streamsSessionDataStore by preferencesDataStore(
    name = "streams_session",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

@Singleton
class StreamsSessionStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    /**
     * Snapshot of the last session. [lastCatalogRefreshAt] is epoch millis, 0 = never. A null sort, media filter,
     * facet, pinned-only or display mode means "no remembered value" and the caller keeps its default.
     * [lastScrollPosition] is the first-visible list position, null = top or none.
     */
    data class Session(
        val lastCatalogRefreshAt: Long,
        val catalogInstalledStamp: String? = null,
        val catalogDismissedStamp: String? = null,
        val lastSort: String? = null,
        /** S0134: the enum name of the media-kind facet last chosen on the catalog screen; null = never stored. */
        val lastMediaFilter: String? = null,
        val lastCategory: String? = null,
        val lastTopic: String? = null,
        val lastLanguage: String? = null,
        val lastCountry: String? = null,
        val lastPinnedOnly: Boolean? = null,
        val lastDisplayMode: String? = null,
        val lastScrollPosition: Int? = null,
    )

    suspend fun read(): Session {
        val prefs = context.streamsSessionDataStore.data.first()
        return Session(
            lastCatalogRefreshAt = prefs[KEY_LAST_CATALOG_REFRESH_AT] ?: 0L,
            catalogInstalledStamp = prefs[KEY_CATALOG_INSTALLED_STAMP],
            catalogDismissedStamp = prefs[KEY_CATALOG_DISMISSED_STAMP],
            lastSort = prefs[KEY_LAST_SORT],
            lastMediaFilter = prefs[KEY_LAST_MEDIA_FILTER],
            lastCategory = prefs[KEY_LAST_CATEGORY],
            lastTopic = prefs[KEY_LAST_TOPIC],
            lastLanguage = prefs[KEY_LAST_LANGUAGE],
            lastCountry = prefs[KEY_LAST_COUNTRY],
            lastPinnedOnly = prefs[KEY_LAST_PINNED_ONLY],
            lastDisplayMode = prefs[KEY_LAST_DISPLAY_MODE],
            lastScrollPosition = prefs[KEY_LAST_SCROLL_POSITION],
        )
    }

    /**
     * S0697: persist the full filter and sort. The facets are nullable; an absent value removes its key, so a
     * cleared facet does not linger across restarts.
     */
    suspend fun writeFilterState(
        sort: String,
        mediaFilter: String,
        category: String?,
        topic: String?,
        language: String?,
        country: String?,
        pinnedOnly: Boolean,
    ) {
        context.streamsSessionDataStore.edit { prefs ->
            prefs[KEY_LAST_SORT] = sort
            prefs[KEY_LAST_MEDIA_FILTER] = mediaFilter
            if (category != null) prefs[KEY_LAST_CATEGORY] = category else prefs.remove(KEY_LAST_CATEGORY)
            if (topic != null) prefs[KEY_LAST_TOPIC] = topic else prefs.remove(KEY_LAST_TOPIC)
            if (language != null) prefs[KEY_LAST_LANGUAGE] = language else prefs.remove(KEY_LAST_LANGUAGE)
            if (country != null) prefs[KEY_LAST_COUNTRY] = country else prefs.remove(KEY_LAST_COUNTRY)
            prefs[KEY_LAST_PINNED_ONLY] = pinnedOnly
        }
    }

    /** S0675: the list or grid mode the person chose, restored on the next open. */
    suspend fun writeDisplayMode(mode: String) {
        context.streamsSessionDataStore.edit { prefs ->
            prefs[KEY_LAST_DISPLAY_MODE] = mode
        }
    }

    /** S0699: remember the first-visible list position so the next open restores the person's place. */
    suspend fun writeScrollPosition(position: Int) {
        context.streamsSessionDataStore.edit { prefs ->
            prefs[KEY_LAST_SCROLL_POSITION] = position
        }
    }

    suspend fun writeCatalogRefreshAt(epochMillis: Long) {
        context.streamsSessionDataStore.edit { prefs ->
            prefs[KEY_LAST_CATALOG_REFRESH_AT] = epochMillis
        }
    }

    /**
     * S4459: the publication stamp of the archive the last successful import installed. Null removes the
     * key, so an import whose response carried no usable header cannot leave the previous stamp standing
     * as a claim about content that has since been replaced.
     */
    suspend fun writeCatalogInstalledStamp(stamp: String?) {
        context.streamsSessionDataStore.edit { prefs ->
            if (stamp != null) {
                prefs[KEY_CATALOG_INSTALLED_STAMP] = stamp
            } else {
                prefs.remove(KEY_CATALOG_INSTALLED_STAMP)
            }
        }
    }

    /** S4459: the publication stamp whose update offer the user closed; a different stamp is offered again. */
    suspend fun writeCatalogDismissedStamp(stamp: String) {
        context.streamsSessionDataStore.edit { prefs ->
            prefs[KEY_CATALOG_DISMISSED_STAMP] = stamp
        }
    }

    private companion object {
        val KEY_LAST_SORT = stringPreferencesKey("last_sort")
        val KEY_LAST_MEDIA_FILTER = stringPreferencesKey("last_media_filter")
        val KEY_LAST_CATEGORY = stringPreferencesKey("last_category")
        val KEY_LAST_TOPIC = stringPreferencesKey("last_topic")
        val KEY_LAST_LANGUAGE = stringPreferencesKey("last_language")
        val KEY_LAST_COUNTRY = stringPreferencesKey("last_country")
        val KEY_LAST_PINNED_ONLY = booleanPreferencesKey("last_pinned_only")
        val KEY_LAST_CATALOG_REFRESH_AT = longPreferencesKey("last_catalog_refresh_at")
        val KEY_LAST_DISPLAY_MODE = stringPreferencesKey("last_display_mode")
        val KEY_LAST_SCROLL_POSITION = intPreferencesKey("last_scroll_position")
        val KEY_CATALOG_INSTALLED_STAMP = stringPreferencesKey("catalog_installed_stamp")
        val KEY_CATALOG_DISMISSED_STAMP = stringPreferencesKey("catalog_dismissed_stamp")
    }
}
