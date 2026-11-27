package com.sza.streamsplayer.distribution

import javax.inject.Inject

class StoreDistribution @Inject constructor() : Distribution {
    override val id: String = "store"

    // The listing address is derived from the frozen application id, the one Play publishes this edition under.
    override val updatesUrl: String = "https://play.google.com/store/apps/details?id=com.sza.streamsplayer"

    // S0135: each watch camera request is confirmed on the phone's notification, so nothing is armed in advance.
    override val offersWatchCameraStandby: Boolean = false
}
