package com.sza.streamsplayer.wear.ui.remotecontrol

import com.sza.streamsplayer.wear.util.warnUnlessCancellation
import com.sza.streamsplayer.data.exchange.DeviceExchangeAccountEntry
import com.sza.streamsplayer.data.exchange.directory.AccountBroadcastDirectory
import com.sza.streamsplayer.data.exchange.directory.DeviceExchangeDeviceRecord
import com.sza.streamsplayer.data.exchange.directory.DeviceExchangeDirectoryWatcher
import com.sza.streamsplayer.data.exchange.directory.DirectoryOpener
import com.sza.streamsplayer.data.exchange.directory.DirectorySnapshot
import com.sza.streamsplayer.data.exchange.directory.DirectoryUpdate
import com.sza.streamsplayer.data.exchange.directory.ExchangeE2eTrust
import com.sza.streamsplayer.data.exchange.session.DeviceExchangeControlStream
import com.sza.streamsplayer.data.exchange.session.DeviceExchangeWelcome
import com.sza.streamsplayer.data.security.e2e.E2ePeer
import com.sza.streamsplayer.data.security.e2e.E2ePeerState
import com.sza.streamsplayer.data.security.e2e.E2eRecipients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

internal data class ExternalControlDirectory(
    val devices: List<DeviceExchangeDeviceRecord> = emptyList(),
    val checked: Boolean = false,
    val reachable: Boolean = false,
    val supported: Boolean = false,
    val complete: Boolean = false,
    val changedKeys: Set<String> = emptySet(),
    /** True when the entry must sign in again to declare `command-v1`, or when the server refused its token. */
    val signInAgain: Boolean = false,
)

/**
 * The account directory of T1 and T3 of the watch's External control screen (STRMOB-0200), copied from the phone's
 * port of FastMediaSorter's manager; its ledger row is the phone's, so a carry there is a carry here. The donor reads
 * the directory, the server's features and the entry's need to sign in again from its account use case and the features its entry record stores; this product holds one account entry and
 * one control stream and stores no server features, so the features are read from the `welcome` of the held stream
 * and the need to sign in again from the stream's sign-in reason and the own record that lacks `command-v1`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class ExternalControlDirectoryManager @Inject constructor(
    private val control: DeviceExchangeControlStream,
    private val trust: ExchangeE2eTrust,
    private val opener: DirectoryOpener,
) {
    fun observe(): Flow<ExternalControlDirectory> = flow {
        coroutineScope {
            val link = MutableStateFlow<Link>(Link.Unanswered)
            val listener = object : DeviceExchangeControlStream.Listener {
                override fun onSessionOpened(welcome: DeviceExchangeWelcome) {
                    link.value = Link.Held(welcome)
                }

                override fun onSessionClosed() {
                    link.update { Link.Closed(lastCarries(it)) }
                }
            }
            control.addListener(listener)
            control.currentWelcome()?.let { link.value = Link.Held(it) }
            val watchdog = launch {
                // The stream reconnects by itself and says nothing until a `welcome` answers.
                delay(AccountBroadcastDirectory.DEFAULT_ANSWER_TIMEOUT_MS)
                link.compareAndSet(Link.Unanswered, Link.Closed(carriesCommands = true))
            }
            try {
                emitAll(
                    combine(control.entry, link, control.signInReason) { entry, held, reason ->
                        directoryOf(entry, held, reason)
                    }.flatMapLatest { it },
                )
            } finally {
                watchdog.cancel()
                control.removeListener(listener)
            }
        }
    }.flowOn(Dispatchers.Default)

    private fun directoryOf(
        entry: DeviceExchangeAccountEntry?,
        held: Link,
        signInReason: String?,
    ): Flow<ExternalControlDirectory> {
        if (entry == null) return flowOf(ExternalControlDirectory(checked = true))
        return when (held) {
            Link.Unanswered -> flowOf(ExternalControlDirectory(supported = true))
            // Never a guest account, and only a server that lists `command` together with `sealed` (item GC).
            is Link.Held -> if (carriesCommands(held.welcome)) {
                watchEntry(entry.deviceId, signInReason != null)
            } else {
                flowOf(ExternalControlDirectory(checked = true))
            }
            is Link.Closed -> flowOf(
                ExternalControlDirectory(
                    checked = true,
                    supported = held.carriesCommands,
                    signInAgain = signInReason != null,
                ),
            )
        }
    }

    private fun watchEntry(ownDeviceId: String, refused: Boolean): Flow<ExternalControlDirectory> =
        DeviceExchangeDirectoryWatcher(control).observe()
            .map<DirectoryUpdate, AccountDirectory?> { update ->
                when (update) {
                    is DirectoryUpdate.Snapshot -> accountDirectory(ownDeviceId, update.directory)
                    DirectoryUpdate.Disconnected -> AccountDirectory.UNREACHABLE
                }
            }
            .onStart { emit(null) }
            .catch { error ->
                if (error !is IOException) throw error
                emit(AccountDirectory.UNREACHABLE)
            }
            .transformLatest { answer ->
                if (answer == null) {
                    // The server answered `hello` and not `list`: no answer inside the window reads as not reachable.
                    delay(AccountBroadcastDirectory.DEFAULT_ANSWER_TIMEOUT_MS)
                    emit(merge(AccountDirectory.UNREACHABLE, refused))
                } else {
                    emit(merge(answer, refused))
                }
            }

    private suspend fun accountDirectory(ownDeviceId: String, snapshot: DirectorySnapshot): AccountDirectory {
        // Opened the way the exchange screen opens it (S0032): the keys of the listed devices are learned or kept.
        try {
            opener.open(ownDeviceId, snapshot)
        } catch (error: Exception) {
            error.warnUnlessCancellation("External control: directory boxes not opened, devices read as delivered")
        }
        val trusted = trust.trusted(ownDeviceId)
        val states = snapshot.devices.associate { it.deviceId to E2eRecipients.state(peer(it), trusted[it.deviceId]) }
        val self = snapshot.devices.firstOrNull { it.deviceId == ownDeviceId }
        return AccountDirectory(
            devices = snapshot.devices.filter { it.canReceiveSealed && states[it.deviceId] == E2ePeerState.TRUSTED },
            changedKeys = states.filterValues { it == E2ePeerState.KEY_CHANGED }.keys,
            needsSignIn = self != null && (COMMAND_V1 !in self.capabilities || !self.canReceiveSealed),
        )
    }

    private fun merge(answer: AccountDirectory?, refused: Boolean): ExternalControlDirectory {
        val reachable = answer != null && answer !== AccountDirectory.UNREACHABLE
        return ExternalControlDirectory(
            devices = answer?.devices.orEmpty(),
            checked = answer != null,
            reachable = reachable,
            supported = true,
            complete = reachable,
            changedKeys = answer?.changedKeys.orEmpty(),
            signInAgain = refused || answer?.needsSignIn == true,
        )
    }

    private fun peer(device: DeviceExchangeDeviceRecord) = E2ePeer(
        deviceId = device.deviceId,
        kem = device.e2eKem,
        capable = DeviceExchangeDeviceRecord.CAPABILITY_E2E_V1 in device.capabilities,
        updatedAtMs = device.writtenAtMs,
    )

    private fun carriesCommands(welcome: DeviceExchangeWelcome): Boolean =
        welcome.accountKind != ACCOUNT_KIND_GUEST && FEATURE_COMMAND in welcome.features && FEATURE_SEALED in welcome.features

    private fun lastCarries(link: Link): Boolean = (link as? Link.Held)?.let { carriesCommands(it.welcome) } ?: true

    private data class AccountDirectory(
        val devices: List<DeviceExchangeDeviceRecord>,
        val changedKeys: Set<String>,
        val needsSignIn: Boolean,
    ) {
        companion object {
            val UNREACHABLE = AccountDirectory(emptyList(), emptySet(), false)
        }
    }

    /** What the control stream told since the entry was set. */
    private sealed interface Link {
        /** No `welcome` answered yet: nothing is known about the server. */
        data object Unanswered : Link

        data class Held(val welcome: DeviceExchangeWelcome) : Link

        /** The stream is closed; [carriesCommands] is what its last `welcome` said, or true while none answered. */
        data class Closed(val carriesCommands: Boolean) : Link
    }

    private companion object {
        const val COMMAND_V1 = "command-v1"
        const val FEATURE_COMMAND = "command"
        const val FEATURE_SEALED = "sealed"
        const val ACCOUNT_KIND_GUEST = "guest"
    }
}
