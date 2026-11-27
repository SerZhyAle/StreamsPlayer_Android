package com.sza.streamsplayer.domain.remotecontrol

import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

/**
 * What the External control screen and its group on the exchange screen read and change: the switch, the grants per
 * controller and class, and the latest log lines. The state itself lives in [RemoteControlRepository]; the account
 * directory, which names the devices the person can pick from, is read by the screen's own directory manager.
 */
class ManageRemoteControlUseCase @Inject constructor(
    private val repository: RemoteControlRepository,
) {
    val listening: Flow<Boolean> get() = repository.listening

    val grants: Flow<List<RemoteControllerGrant>> get() = repository.grants

    val recentLog: Flow<List<RemoteCommandLogEntry>> get() = repository.recentLog

    suspend fun setListening(on: Boolean) = repository.setListening(on)

    /** A new grant carries only `safe` with `always` (REMOTE-CONTROL rules 9 and 10). */
    suspend fun grant(deviceId: String, deviceName: String) = repository.grant(deviceId, deviceName)

    suspend fun revoke(deviceId: String) = repository.revoke(deviceId)

    suspend fun denyClass(deviceId: String, riskClass: RemoteRiskClass) =
        repository.setClassMode(deviceId, riskClass, null)

    suspend fun setMode(deviceId: String, riskClass: RemoteRiskClass, mode: RemoteConsentMode) =
        repository.setClassMode(deviceId, riskClass, mode)
}
