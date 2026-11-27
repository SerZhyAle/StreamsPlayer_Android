package com.sza.streamsplayer.data.delivery

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.sza.streamsplayer.domain.delivery.DeliverableSet
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * S0064: the two marker-store operations the uninstall path rests on - a payload goes with its
 * directory and nothing beside it, and a stamp goes without touching the flag or the other set's
 * stamp. The payload cases run against real files; the preferences run in memory, since the unit
 * under test owns its prefs keys, not DataStore's file persistence.
 */
class InstalledSetMarkerStoreUninstallTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun store(): InstalledSetMarkerStore {
        val context = mockk<Context>()
        every { context.filesDir } returns tmp.root
        // In-memory DataStore: the unit under test owns its own prefs keys, not the file-rename
        // persistence of PreferenceDataStoreFactory, whose desktop-JVM storage cannot rename over
        // its own read handle on Windows (as KeystoreBroadcastPasswordStoreTest records). The
        // payload-directory cases below stay on real files.
        return InstalledSetMarkerStore(context, MemoryPreferencesDataStore())
    }

    private class MemoryPreferencesDataStore : DataStore<Preferences> {
        private val state = MutableStateFlow<Preferences>(emptyPreferences())
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            state.value = transform(state.value)
            return state.value
        }
    }

    private fun payloadFile(set: DeliverableSet, name: String): File =
        File(File(File(tmp.root, "delivery"), set.name), name).also {
            it.parentFile!!.mkdirs()
            it.writeText("x")
        }

    @Test
    fun `deletePayload removes the whole directory of that set and leaves the other set`() {
        val store = store()
        payloadFile(DeliverableSet.CHANNEL_PREVIEW_ATLAS, "channel-preview-tiles.zip")
        payloadFile(DeliverableSet.CHANNEL_PREVIEW_ATLAS, "channel-preview-coords.json")
        payloadFile(DeliverableSet.STREAM_LOGO_ATLAS, "stream-logo-tiles.zip")
        assertTrue(store.isPayloadPresent(DeliverableSet.CHANNEL_PREVIEW_ATLAS))

        store.deletePayload(DeliverableSet.CHANNEL_PREVIEW_ATLAS)

        assertFalse(store.isPayloadPresent(DeliverableSet.CHANNEL_PREVIEW_ATLAS))
        assertTrue(store.isPayloadPresent(DeliverableSet.STREAM_LOGO_ATLAS))
    }

    @Test
    fun `deletePayload on a set that is not there changes nothing`() {
        val store = store()

        store.deletePayload(DeliverableSet.STREAM_LOGO_ATLAS)

        assertFalse(store.isPayloadPresent(DeliverableSet.STREAM_LOGO_ATLAS))
    }

    @Test
    fun `clearStamp removes the stamp of that set only and keeps its flag`() = runBlocking {
        val store = store()
        store.setInstalled(DeliverableSet.CHANNEL_PREVIEW_ATLAS, true)
        store.setStamp(DeliverableSet.CHANNEL_PREVIEW_ATLAS, "preview-stamp")
        store.setStamp(DeliverableSet.STREAM_LOGO_ATLAS, "logo-stamp")

        store.clearStamp(DeliverableSet.CHANNEL_PREVIEW_ATLAS)

        assertNull(store.installedStamp(DeliverableSet.CHANNEL_PREVIEW_ATLAS))
        assertEquals("logo-stamp", store.installedStamp(DeliverableSet.STREAM_LOGO_ATLAS))
        assertTrue(store.installedFlagFlow(DeliverableSet.CHANNEL_PREVIEW_ATLAS).first())
    }
}
