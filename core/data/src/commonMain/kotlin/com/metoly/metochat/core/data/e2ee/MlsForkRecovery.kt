@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** ADR 0078 §2: stop after this many failed attempts and require an explicit user decision. */
internal const val MlsForkRecoveryAttemptLimit = 2

/**
 * Largest divergent set still treated as "known and small" for `readd`. A starting value, not a
 * measured one: P04-061 should tune it. Above it, or with no known set, recovery must `reboot`.
 */
internal const val MlsForkReaddMaxDevices = 3

/** The ADR 0078 §2 procedure chosen for one recorded suspicion. */
internal sealed interface MlsForkRecoveryPlan {
    /** Remove and re-add exactly these forked leaves with fresh KeyPackages. */
    data class Readd(val devices: Set<Pair<String, String>>) : MlsForkRecoveryPlan

    /** New group id, migrated group-context extensions, everyone re-invited. */
    data object Reboot : MlsForkRecoveryPlan

    /** The attempt bound is spent: recovery stops and sending stays blocked. */
    data object Stop : MlsForkRecoveryPlan
}

/** Pure ADR 0078 §2 policy; it never performs recovery and never reads the network. */
internal object MlsForkRecoveryPlanner {
    fun plan(suspicion: MlsForkSuspicion): MlsForkRecoveryPlan = when {
        suspicion.recoveryAttemptsStarted >= MlsForkRecoveryAttemptLimit -> MlsForkRecoveryPlan.Stop
        suspicion.divergentPeerDevices.isNotEmpty() &&
            suspicion.divergentPeerDevices.size <= MlsForkReaddMaxDevices ->
            MlsForkRecoveryPlan.Readd(suspicion.divergentPeerDevices)
        else -> MlsForkRecoveryPlan.Reboot
    }
}

internal enum class MlsForkRecoveryOutcome { Recovered, Failed }

/**
 * The native/DS side of `readd` and `reboot`. Both need OpenMLS `fork-resolution` helpers and DS
 * support that do not exist yet; [available] lets the coordinator refuse before spending an attempt.
 * Implementations must preserve old history read-only and must never perform an external rejoin.
 */
internal interface MlsForkRecoveryExecutor {
    val available: Boolean

    suspend fun readd(
        accountId: String,
        deviceId: String,
        conversationId: String,
        devices: Set<Pair<String, String>>,
    ): MlsForkRecoveryOutcome

    suspend fun reboot(accountId: String, deviceId: String, conversationId: String): MlsForkRecoveryOutcome
}

/** Production executor until the native helpers ship: nothing is attempted, nothing is counted. */
internal object UnavailableMlsForkRecoveryExecutor : MlsForkRecoveryExecutor {
    override val available: Boolean = false

    override suspend fun readd(
        accountId: String,
        deviceId: String,
        conversationId: String,
        devices: Set<Pair<String, String>>,
    ): MlsForkRecoveryOutcome = MlsForkRecoveryOutcome.Failed

    override suspend fun reboot(accountId: String, deviceId: String, conversationId: String): MlsForkRecoveryOutcome =
        MlsForkRecoveryOutcome.Failed
}

internal sealed interface MlsForkRecoveryResult {
    /** No recorded suspicion for this conversation; nothing was attempted. */
    data object NotSuspected : MlsForkRecoveryResult

    /** The helper reported success and the suspicion was lifted. */
    data class Recovered(val plan: MlsForkRecoveryPlan) : MlsForkRecoveryResult

    /** The helper failed; the conversation stays blocked. [attemptsStarted] counts this attempt. */
    data class Failed(val plan: MlsForkRecoveryPlan, val attemptsStarted: Int) : MlsForkRecoveryResult

    /** The attempt bound is spent: no further automatic or repeated attempt is made. */
    data object Stopped : MlsForkRecoveryResult

    /** Recovery could not run safely (no helper, unreadable record, or attempt not persisted). */
    data object Unavailable : MlsForkRecoveryResult
}

/**
 * P04-059's orchestration. Only the user-confirmed entry point may start an attempt, and an attempt
 * is durably reserved **before** the helper runs, so neither a crash nor a retry can exceed
 * [MlsForkRecoveryAttemptLimit]. A failed or unknown outcome keeps the conversation blocked.
 */
internal class MlsForkRecoveryCoordinator(
    private val suspicions: MlsForkSuspicionStore,
    private val executor: MlsForkRecoveryExecutor,
    private val owner: LocalDataOwner,
    private val identity: DeviceIdentity,
) {
    private val log = Logger.withTag("MlsForkRecovery")
    private val mutex = Mutex()

    suspend fun recoverAfterUserConfirmation(conversationId: String): MlsForkRecoveryResult = mutex.withLock {
        val accountId = owner.userId.value?.takeIf { it.isNotBlank() } ?: return@withLock MlsForkRecoveryResult.Unavailable
        val deviceId = runCatching { identity.deviceInfo().deviceId }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: return@withLock MlsForkRecoveryResult.Unavailable
        val suspicion = when (val read = suspendRunCatching { suspicions.read(deviceId, conversationId) }.getOrNull()) {
            MlsForkSuspicionRead.None -> return@withLock MlsForkRecoveryResult.NotSuspected
            is MlsForkSuspicionRead.Suspected -> read.suspicion
            MlsForkSuspicionRead.Unavailable, null -> return@withLock MlsForkRecoveryResult.Unavailable
        }
        val plan = MlsForkRecoveryPlanner.plan(suspicion)
        if (plan == MlsForkRecoveryPlan.Stop) {
            log.w { "[MLS-DIAG] fork recovery bound reached code=${MlsFailureCode.ForkSuspected.value}" }
            return@withLock MlsForkRecoveryResult.Stopped
        }
        if (!executor.available) return@withLock MlsForkRecoveryResult.Unavailable
        val reserved = suspendRunCatching {
            suspicions.reserveRecoveryAttempt(deviceId, conversationId, MlsForkRecoveryAttemptLimit)
        }.getOrNull() ?: return@withLock MlsForkRecoveryResult.Unavailable

        val outcome = suspendRunCatching {
            when (plan) {
                is MlsForkRecoveryPlan.Readd -> executor.readd(accountId, deviceId, conversationId, plan.devices)
                MlsForkRecoveryPlan.Reboot -> executor.reboot(accountId, deviceId, conversationId)
                MlsForkRecoveryPlan.Stop -> MlsForkRecoveryOutcome.Failed
            }
        }.getOrDefault(MlsForkRecoveryOutcome.Failed)
        when (outcome) {
            MlsForkRecoveryOutcome.Recovered -> {
                if (suspendRunCatching { suspicions.resolve(deviceId, conversationId) }.getOrDefault(false)) {
                    MlsForkRecoveryResult.Recovered(plan)
                } else {
                    // The group may be healthy, but the block cannot be lifted without the durable write.
                    log.w { "[MLS-DIAG] fork recovery succeeded but suspicion not cleared code=${MlsFailureCode.StorageUnavailable.value}" }
                    MlsForkRecoveryResult.Unavailable
                }
            }
            MlsForkRecoveryOutcome.Failed -> {
                log.w { "[MLS-DIAG] fork recovery attempt failed attempt=$reserved code=${MlsFailureCode.ForkSuspected.value}" }
                MlsForkRecoveryResult.Failed(plan, reserved)
            }
        }
    }
}
