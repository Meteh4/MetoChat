@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.domain.connectivity.repository.LiveUpdatesRepository
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Native, authenticated group boundary for OpenMLS past-epoch message-secret maintenance. */
internal interface MlsPastEpochSecretCleanup {
    /**
     * Runs OpenMLS's bounded seven-day deletion for one owner/device/group scope. A refusal is a
     * maintenance miss, not permission to enumerate or delete provider rows from Kotlin.
     */
    suspend fun deletePastEpochSecrets(localDeviceId: String, groupId: ByteArray): Boolean
}

/** Targets without a native OpenMLS group operation remain fail-closed and do no storage work. */
internal object UnavailableMlsPastEpochSecretCleanup : MlsPastEpochSecretCleanup {
    override suspend fun deletePastEpochSecrets(localDeviceId: String, groupId: ByteArray): Boolean = false
}

/** Registered groups are bounded, binary-safe keys; the registry never contains secret material. */
private class RegisteredMlsGroup(groupId: ByteArray) {
    val bytes: ByteArray = groupId.copyOf()

    override fun equals(other: Any?): Boolean =
        other is RegisteredMlsGroup && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = bytes.contentHashCode()
}

/**
 * Schedules native past-epoch maintenance from the existing process foreground signal and after a
 * successful receive/catch-up commit.
 *
 * The coordinator does not list, decode, or delete message-secret records. It only remembers a
 * bounded set of opaque group identifiers observed by the authenticated receive path and delegates
 * each maintenance operation to the native OpenMLS processor. The startup gate is included in the
 * foreground trigger so a process never mutates a group while owner recovery is still running.
 */
internal class MlsPastEpochSecretCleanupCoordinator(
    private val liveUpdates: LiveUpdatesRepository,
    private val startup: MlsReceiveRecoveryStartup,
    private val owner: LocalDataOwner,
    private val identity: DeviceIdentity,
    private val cleanup: MlsPastEpochSecretCleanup,
    applicationScope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val groupStateDeletion: MlsGroupStateDeletionCoordinator? = null,
    /**
     * ADR 0078 §1's foreground replenishment trigger. A provider rather than an injected coordinator:
     * the KeyPackage owner is the lifecycle coordinator, which is reachable from this class's own
     * dependencies, so a direct reference would close a Koin cycle while the graph is being built. The
     * lambda defers that lookup to the moment a foreground event actually happens.
     */
    private val keyPackageTopUp: suspend () -> Unit = {},
    /** ADR 0078 §2: run due leaf self-updates on foreground, after startup recovery is ready. */
    private val selfUpdateDue: suspend () -> Unit = {},
) : MlsPastEpochSecretMaintenance {

    private val log = Logger.withTag("MlsLifecycle")
    private val groupsMutex = Mutex()
    private val groups = LinkedHashSet<RegisteredMlsGroup>()

    init {
        applicationScope.launch {
            combine(liveUpdates.isAppInForeground, startup.state) { foreground, state ->
                foreground && state is MlsStartupRecoveryState.Ready
            }
                .distinctUntilChanged()
                .collect { shouldSweep ->
                    if (shouldSweep) {
                        // Re-check and hold the same mutex used by receives. A foreground event can
                        // race an owner transition after the combined flow emitted Ready.
                        startup.withReadyReceive { sweepRegisteredGroups() }
                        // Deliberately outside withReadyReceive: a top-up publishes public mailbox rows,
                        // mutates no group state, and holds network calls, which the receive mutex must
                        // never wait for. It also must not be able to kill this collector — the same
                        // coroutine drives past-epoch maintenance — so a failure is logged and dropped,
                        // and the next resume, send, or Welcome retries it.
                        try {
                            keyPackageTopUp()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Throwable) {
                            log.w {
                                "KeyPackage foreground top-up failed; deferred " +
                                    "code=${MlsFailureCode.ProviderUnavailable.value}"
                            }
                        }
                        try {
                            selfUpdateDue()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Throwable) {
                            log.w {
                                "Foreground self-update cadence pass failed; deferred " +
                                    "code=${MlsFailureCode.ProviderUnavailable.value}"
                            }
                        }
                    }
                }
        }
        applicationScope.launch {
            // Do not treat StateFlow's initial replay as an owner transition. The registry may be
            // populated before this collector gets its first dispatch; clearing on that replay
            // would make a freshly registered group disappear nondeterministically. Only a real
            // handover (including sign-out) invalidates the opaque group ids.
            var observedOwner = owner.userId.value
            owner.userId.collect { userId ->
                if (userId != observedOwner) {
                    groupsMutex.withLock { clearGroupsLocked() }
                    observedOwner = userId
                }
            }
        }
    }

    override suspend fun registerGroup(groupId: ByteArray): Boolean {
        if (groupId.isEmpty() || groupId.size > MAX_GROUP_ID_BYTES) return false
        val allowed = groupStateDeletion?.registerGroup(groupId) ?: true
        if (!allowed) return false
        groupsMutex.withLock {
            val registered = RegisteredMlsGroup(groupId)
            groups.remove(registered)
            if (groups.size >= MAX_REGISTERED_GROUPS) {
                val oldest = groups.iterator().next()
                groups.remove(oldest)
            }
            groups.add(registered)
        }
        return true
    }

    /** Called while the receive startup mutex is already held after provider commit/catch-up. */
    override suspend fun afterCatchUp(localDeviceId: String, groupId: ByteArray) {
        if (!registerGroup(groupId)) return
        runCleanup(localDeviceId, groupId)
    }

    private suspend fun sweepRegisteredGroups() {
        val localDeviceId = try {
            withContext(ioDispatcher) { identity.deviceInfo().deviceId }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return
        }
        if (localDeviceId.isBlank()) return

        val snapshot = groupsMutex.withLock {
            groups.map { it.bytes.copyOf() }
        }
        for (groupId in snapshot) {
            try {
                runCleanup(localDeviceId, groupId)
            } finally {
                groupId.fill(0)
            }
        }
    }

    private suspend fun runCleanup(localDeviceId: String, groupId: ByteArray) {
        val scopedGroupId = groupId.copyOf()
        try {
            cleanup.deletePastEpochSecrets(localDeviceId, scopedGroupId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // OpenMLS's MaxEpochs(5) policy remains the hard bound when this maintenance pass is
            // unavailable. Never turn a cleanup failure into a Kotlin-side storage operation.
        } finally {
            scopedGroupId.fill(0)
        }
    }

    private fun clearGroupsLocked() {
        groups.forEach { it.bytes.fill(0) }
        groups.clear()
    }

    private companion object {
        const val MAX_GROUP_ID_BYTES: Int = 255
        /** Prevent untrusted/replayed transport rows from growing this process registry forever. */
        const val MAX_REGISTERED_GROUPS: Int = 256
    }
}

/** Lifecycle hooks consumed by the native receive path without exposing OpenMLS types. */
internal interface MlsPastEpochSecretMaintenance {
    /** Returns false when the authenticated deletion coordinator refuses the GroupId. */
    suspend fun registerGroup(groupId: ByteArray): Boolean

    suspend fun afterCatchUp(localDeviceId: String, groupId: ByteArray)
}

internal object UnavailableMlsPastEpochSecretMaintenance : MlsPastEpochSecretMaintenance {
    override suspend fun registerGroup(groupId: ByteArray): Boolean = true

    override suspend fun afterCatchUp(localDeviceId: String, groupId: ByteArray) = Unit
}
