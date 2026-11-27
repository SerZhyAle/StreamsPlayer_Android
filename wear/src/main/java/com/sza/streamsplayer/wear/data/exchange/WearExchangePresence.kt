package com.sza.streamsplayer.wear.data.exchange

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Donor presence policy narrowed to S0022's visible broadcast/player screens, with no linger or service holder.
 *
 * S0038: a visible streams list in its Own category also needs the control stream, to read the account directory.
 * S0069: a live broadcast holds the stream itself through the publisher (DEVICE-EXCHANGE items DT and BM), so this
 * policy only decides the time outside a broadcast.
 */
@Singleton
class WearExchangePresence @Inject constructor() {
    private var screen = false
    private var listing = false
    private var resumed = false
    private var interactive = false
    private var commandTarget = false
    private var backgroundPlayback = false
    private val mutableConnection = MutableStateFlow(false)

    /**
     * Something needs the control stream: a broadcast or player screen, or the Own list reading the directory - and,
     * while the person listens to commands (REMOTE-CONTROL rule 8), any screen of the app in front or its background
     * audio, so the target can be reached while the app runs (DEVICE-EXCHANGE item BM).
     */
    val connection = mutableConnection.asStateFlow()

    @Synchronized fun screen(open: Boolean) { screen = open; publish() }
    @Synchronized fun listing(open: Boolean) { listing = open; publish() }
    @Synchronized fun resumed(value: Boolean) { resumed = value; publish() }
    @Synchronized fun interactive(value: Boolean) { interactive = value; publish() }
    @Synchronized fun commandTarget(listening: Boolean) { commandTarget = listening; publish() }
    @Synchronized fun backgroundPlayback(playing: Boolean) { backgroundPlayback = playing; publish() }

    private fun publish() {
        mutableConnection.value = isWanted(screen || listing, resumed, interactive) ||
            isTargetWanted(commandTarget, resumed && interactive, backgroundPlayback)
    }

    companion object {
        fun isWanted(screen: Boolean, resumed: Boolean, interactive: Boolean) = screen && resumed && interactive

        fun isTargetWanted(listening: Boolean, inFront: Boolean, backgroundPlayback: Boolean) =
            listening && (inFront || backgroundPlayback)
    }
}
