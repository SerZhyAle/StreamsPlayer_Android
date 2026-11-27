package com.sza.streamsplayer.domain.usecase.broadcast

import com.sza.streamsplayer.data.broadcast.auth.BroadcastCredentialRegistry
import com.sza.streamsplayer.data.broadcast.auth.BroadcastLinkChoice
import com.sza.streamsplayer.domain.model.AppSettings
import com.sza.streamsplayer.domain.model.BroadcastLinkPasswordMode
import com.sza.streamsplayer.domain.model.BroadcastSettings
import com.sza.streamsplayer.domain.repository.BroadcastLinkPasswordStore
import com.sza.streamsplayer.domain.repository.SettingsRepository
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class SetBroadcastLinkPasswordUseCaseTest {

    private class FakeSettings(initial: AppSettings) : SettingsRepository {
        private val flow = MutableStateFlow(initial)
        override fun getSettings(): Flow<AppSettings> = flow
        override suspend fun updateSettings(settings: AppSettings) {
            flow.value = settings
        }
        override suspend fun updateSettings(transform: suspend (AppSettings) -> AppSettings) {
            flow.value = transform(flow.value)
        }
    }

    private val credentials = BroadcastCredentialRegistry(Dispatchers.Unconfined)
    private val settings = FakeSettings(
        AppSettings(broadcast = BroadcastSettings(linkPasswordMode = BroadcastLinkPasswordMode.AUTO)),
    )
    private val useCase = SetBroadcastLinkPasswordUseCase(
        settings,
        mockk<BroadcastLinkPasswordStore>(relaxed = true),
        credentials,
    )

    @Test
    fun `with no live broadcast the dialog opens on the remembered mode`() = runTest {
        assertEquals(BroadcastLinkPasswordMode.AUTO, useCase.currentMode())
    }

    @Test
    fun `a live open link wins over a remembered automatic mode`() = runTest {
        credentials.begin("b1", BroadcastLinkChoice.Open)

        assertEquals(BroadcastLinkPasswordMode.NONE, useCase.currentMode())
    }

    @Test
    fun `a live generated link wins over a remembered none mode`() = runTest {
        settings.updateSettings(
            AppSettings(broadcast = BroadcastSettings(linkPasswordMode = BroadcastLinkPasswordMode.NONE)),
        )
        credentials.begin("b1", BroadcastLinkChoice.Generated)

        assertEquals(BroadcastLinkPasswordMode.AUTO, useCase.currentMode())
    }

    @Test
    fun `a live custom link reads as custom and the remembered mode returns once it ends`() = runTest {
        credentials.begin("b1", BroadcastLinkChoice.Custom("secret"))
        assertEquals(BroadcastLinkPasswordMode.CUSTOM, useCase.currentMode())

        credentials.end()

        assertEquals(BroadcastLinkPasswordMode.AUTO, useCase.currentMode())
    }
}
