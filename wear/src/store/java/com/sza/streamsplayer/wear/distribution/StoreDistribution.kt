package com.sza.streamsplayer.wear.distribution

import javax.inject.Inject

class StoreDistribution @Inject constructor() : Distribution {
    override val id: String = "store"
    override val startsListeningAutomatically: Boolean = false
}
