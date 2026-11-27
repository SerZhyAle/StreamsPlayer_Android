package com.sza.streamsplayer.broadcast

import com.sza.streamsplayer.data.exchange.publish.BroadcastExchangePublisher
import javax.inject.Inject

/**
 * The single entry of a deliberate end of the live broadcast (contract LIVE-BROADCAST item T, DEVICE-EXCHANGE item
 * DX): the person's stop, signing out, closing the app. A broadcast service calls it before it closes any stream, so
 * the exchange server hears `broadcast-end` and the relay upload ends cleanly while the streams are still open.
 *
 * Safe on the main thread: every network write runs elsewhere and every wait is bounded, so a dead server delays the
 * stop by at most the publisher's two bounds, and without an exchange entry nothing is waited for. A process killed
 * by the system never gets here, and stays a lost connection for its viewers.
 */
class AnnounceBroadcastEndUseCase @Inject constructor(
    private val publisher: BroadcastExchangePublisher,
) {

    /** True when `broadcast-end` was written; false with no announcement, no control stream or a failed write. */
    operator fun invoke(): Boolean {
        return publisher.endDeliberately()
    }

    companion object {
        /** How long one stream kind waits for its end signals - the RTCP BYE, the closing chunk - to be written. */
        const val STREAM_END_TIMEOUT_MS = 500L
    }
}
