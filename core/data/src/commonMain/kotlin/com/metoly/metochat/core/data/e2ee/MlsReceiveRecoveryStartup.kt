@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Typed status exposed to the app-startup/native bridge boundary. */
internal sealed interface MlsStartupRecoveryState {
    /** No owner/provider has been supplied for this process yet. */
    data object NotStarted : MlsStartupRecoveryState

    /** Recovery is the only operation allowed to inspect pending receive fences at this moment. */
    data object Running : MlsStartupRecoveryState

    /** Every pending row is either repaired or safely discarded at its authenticated pre-state. */
    data class Ready(
        val repaired: Int,
        val rolledBack: Int,
    ) : MlsStartupRecoveryState

    /** At least one row remains unresolved; callers must not release its message as committed. */
    data class Blocked(
        val count: Int,
        val reasons: List<MlsRecoveryBlockReason>,
    ) : MlsStartupRecoveryState

    /** The journal could not be read, so no receive is declared safe. */
    data object JournalUnavailable : MlsStartupRecoveryState

    /** The native/provider bridge is not installed or is not ready for this process. */
    data object ProviderUnavailable : MlsStartupRecoveryState

    /** An unexpected non-cancellation failure stopped recovery; the process remains fail-closed. */
    data object Failed : MlsStartupRecoveryState
}

/** Provider-independent port used by startup code and easily replaced by the native adapter. */
internal fun interface MlsReceiveRecoveryPort {
    suspend fun recover(provider: MlsProviderStateReader): MlsRecoveryRun
}

/**
 * Hook for the native OpenMLS adapter. Returning null is deliberately different from an empty
 * journal: the process has no authenticated provider state reader, so pending receives remain
 * fenced and the caller must not release plaintext.
 */
internal fun interface MlsProviderStateReaderFactory {
    suspend fun open(ownerId: String, localDeviceId: String): MlsProviderStateReader?
}

/** Default until the native OpenMLS provider/state-reader bridge is installed. */
internal object UnavailableMlsProviderStateReaderFactory : MlsProviderStateReaderFactory {
    override suspend fun open(ownerId: String, localDeviceId: String): MlsProviderStateReader? = null
}

/**
 * Serializes startup/reconnect recovery attempts and turns the journal result into a fail-closed
 * lifecycle state.
 *
 * The app/native entry point supplies a provider reader only after the authenticated OpenMLS core is
 * initialized and the local owner is active. Calling this more than once is safe: the underlying
 * journal/dedupe boundary is idempotent, while the mutex prevents two workers from inspecting or
 * repairing the same pending receive concurrently.
 */
internal class MlsReceiveRecoveryStartup(
    private val recovery: MlsReceiveRecoveryPort,
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow<MlsStartupRecoveryState>(MlsStartupRecoveryState.NotStarted)

    val state: StateFlow<MlsStartupRecoveryState> = _state.asStateFlow()

    /** Receive processing is fenced until startup recovery has produced an explicit Ready state. */
    fun canAcceptReceives(): Boolean = state.value is MlsStartupRecoveryState.Ready

    suspend fun runAtStartup(provider: MlsProviderStateReader): MlsStartupRecoveryState = mutex.withLock {
        _state.value = MlsStartupRecoveryState.Running
        val run = try {
            recovery.recover(provider)
        } catch (cancelled: CancellationException) {
            _state.value = MlsStartupRecoveryState.NotStarted
            throw cancelled
        } catch (_: Exception) {
            _state.value = MlsStartupRecoveryState.Failed
            return@withLock MlsStartupRecoveryState.Failed
        }
        val next = run.toStartupState()
        _state.value = next
        next
    }

    suspend fun markProviderUnavailable(): MlsStartupRecoveryState = mutex.withLock {
        _state.value = MlsStartupRecoveryState.ProviderUnavailable
        _state.value
    }

    suspend fun markFailed(): MlsStartupRecoveryState = mutex.withLock {
        _state.value = MlsStartupRecoveryState.Failed
        _state.value
    }

    suspend fun reset(): MlsStartupRecoveryState = mutex.withLock {
        _state.value = MlsStartupRecoveryState.NotStarted
        _state.value
    }

    private fun MlsRecoveryRun.toStartupState(): MlsStartupRecoveryState = when (this) {
        MlsRecoveryRun.JournalUnavailable -> MlsStartupRecoveryState.JournalUnavailable
        is MlsRecoveryRun.Completed -> {
            val blocked = outcomes.filterIsInstance<MlsRecoveryOutcome.Blocked>()
            if (blocked.isNotEmpty()) {
                MlsStartupRecoveryState.Blocked(
                    count = blocked.size,
                    reasons = blocked.map { it.reason }.distinct(),
                )
            } else {
                MlsStartupRecoveryState.Ready(
                    repaired = outcomes.count { it is MlsRecoveryOutcome.Recovered },
                    rolledBack = outcomes.count { it is MlsRecoveryOutcome.RolledBack },
                )
            }
        }
    }
}

/**
 * Process-start orchestration. It waits for the owner boundary before asking a native bridge for a
 * provider reader, then runs recovery before that owner can use the receive path. Owner changes
 * cancel the previous attempt, so a reader opened for another account cannot finish against this
 * account's journal.
 *
 * The default factory is intentionally unavailable until a real native OpenMLS adapter is wired.
 * That leaves the startup state fenced rather than pretending an empty journal or a legacy cipher
 * is safe.
 */
internal class MlsReceiveRecoverySupervisor(
    owner: LocalDataOwner,
    identity: DeviceIdentity,
    providerFactory: MlsProviderStateReaderFactory,
    private val startup: MlsReceiveRecoveryStartup,
    applicationScope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
) {
    init {
        applicationScope.launch {
            owner.userId
                .distinctUntilChanged()
                .collectLatest { ownerId ->
                    if (ownerId == null) {
                        startup.reset()
                        return@collectLatest
                    }
                    try {
                        val localDeviceId = withContext(ioDispatcher) { identity.deviceInfo().deviceId }
                        val provider = providerFactory.open(ownerId, localDeviceId)
                        if (provider == null) {
                            startup.markProviderUnavailable()
                        } else {
                            startup.runAtStartup(provider)
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        startup.markFailed()
                    }
                }
        }
    }
}
