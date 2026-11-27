package com.sza.streamsplayer.domain.usecase.broadcast

import com.sza.streamsplayer.data.broadcast.auth.BroadcastLinkChoice
import com.sza.streamsplayer.domain.model.BroadcastLinkPasswordMode
import com.sza.streamsplayer.domain.model.BroadcastLinkPasswordRules
import com.sza.streamsplayer.domain.repository.BroadcastLinkPasswordStore
import com.sza.streamsplayer.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.first
import javax.inject.Inject

/**
 * S4405: the link protection the next announcement starts with, from the remembered mode. A restored backup carries
 * CUSTOM without the password, and a stored password the rule no longer accepts is no password either - both fall
 * back to a generated one, never to an open link.
 */
class ResolveBroadcastLinkChoiceUseCase @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val linkPasswordStore: BroadcastLinkPasswordStore,
) {
    /** S4440: the setting as the person left it. */
    suspend fun rememberedMode(): BroadcastLinkPasswordMode =
        settingsRepository.getSettings().first().broadcast.linkPasswordMode

    suspend operator fun invoke(): BroadcastLinkChoice {
        val mode = rememberedMode()
        return when (mode) {
            BroadcastLinkPasswordMode.NONE -> BroadcastLinkChoice.Open
            BroadcastLinkPasswordMode.CUSTOM -> linkPasswordStore.get()
                ?.takeIf { BroadcastLinkPasswordRules.validate(it) == BroadcastLinkPasswordRules.Verdict.OK }
                ?.let(BroadcastLinkChoice::Custom)
                ?: BroadcastLinkChoice.Generated
            BroadcastLinkPasswordMode.AUTO -> BroadcastLinkChoice.Generated
        }
    }
}
