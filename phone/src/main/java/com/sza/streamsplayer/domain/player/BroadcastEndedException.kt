package com.sza.streamsplayer.domain.player

import java.io.IOException

/**
 * LIVE-BROADCAST item T: the background audio service read a deliberate end of the broadcast it played. It carries the
 * channel's stored address and name, so the window that shows the end can offer the explicit reconnect.
 */
class BroadcastEndedException(val channelUrl: String?, val channelTitle: String) : IOException("Broadcast ended")
