@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.device.MlsDeviceDirectorySource
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.io.encoding.Base64
import kotlin.random.Random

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

internal enum class MlsForkRecoveryOutcome {
    Recovered,
    /** Failure definitely before any DS request could be submitted. */
    Failed,
    /** DS acceptance or local durability may have occurred; never treat this as a rejection. */
    Uncertain,
}

/**
 * The native/DS side of `readd` and `reboot`. The OpenMLS `fork-resolution` helpers ship with the
 * platform adapter ([NativeMlsForkRecoveryExecutor]); [supports] lets the coordinator refuse
 * an unavailable plan before spending an attempt. Implementations must preserve
 * old history read-only and must never perform an external rejoin.
 */
internal interface MlsForkRecoveryExecutor {
    val available: Boolean

    /** Whether this particular plan can run end-to-end; checked before attempt reservation. */
    fun supports(plan: MlsForkRecoveryPlan): Boolean

    suspend fun readd(
        accountId: String,
        deviceId: String,
        conversationId: String,
        devices: Set<Pair<String, String>>,
    ): MlsForkRecoveryOutcome

    suspend fun reboot(accountId: String, deviceId: String, conversationId: String): MlsForkRecoveryOutcome
}

/** Platform fallback where no native adapter is bound: nothing is attempted, nothing is counted. */
internal object UnavailableMlsForkRecoveryExecutor : MlsForkRecoveryExecutor {
    override val available: Boolean = false
    override fun supports(plan: MlsForkRecoveryPlan): Boolean = false

    override suspend fun readd(
        accountId: String,
        deviceId: String,
        conversationId: String,
        devices: Set<Pair<String, String>>,
    ): MlsForkRecoveryOutcome = MlsForkRecoveryOutcome.Failed

    override suspend fun reboot(accountId: String, deviceId: String, conversationId: String): MlsForkRecoveryOutcome =
        MlsForkRecoveryOutcome.Failed
}

/**
 * The real P04-059 helper: it drives the staged OpenMLS fork commits end to end — KeyPackage
 * selection from the directory, native staging through [MlsNativeOutgoingAdapter.readdForkGroup]
 * / [MlsNativeOutgoingAdapter.rebootForkGroup], the exact DS receipt match the membership path
 * uses, and only then the provider flush. Old history is never written and nothing is ever
 * re-joined from an external source.
 *
 * The native reboot helper can stage a clean-slate group, but today's DS accepts a commit only under
 * the conversation's registered group id (`EM017 wrong_mls_group`) and no safe atomic reboot
 * protocol exists yet. Reboot is unavailable before reservation and direct calls refuse before
 * staging; this does not implement or validate rotation.
 */
internal class NativeMlsForkRecoveryExecutor(
    private val native: MlsNativeOutgoingAdapter,
    private val source: MlsDeviceDirectorySource,
) : MlsForkRecoveryExecutor {
    private val log = Logger.withTag("MlsForkRecoveryNative")
    private val groupIdBase64 = Base64.Default
    private val transportBase64 = Base64.Default

    override val available: Boolean get() = native.enabled

    override fun supports(plan: MlsForkRecoveryPlan): Boolean = when (plan) {
        is MlsForkRecoveryPlan.Readd -> available
        MlsForkRecoveryPlan.Reboot, MlsForkRecoveryPlan.Stop -> false
    }

    override suspend fun readd(
        accountId: String,
        deviceId: String,
        conversationId: String,
        devices: Set<Pair<String, String>>,
    ): MlsForkRecoveryOutcome = recover(
        accountId = accountId,
        deviceId = deviceId,
        conversationId = conversationId,
        requiredDevices = devices,
        reboot = false,
    )

    override suspend fun reboot(accountId: String, deviceId: String, conversationId: String): MlsForkRecoveryOutcome {
        // Defense in depth for any caller outside the coordinator. Do not stage or touch the DS
        // until the atomic rotation/commit protocol and generation-aware catch-up are implemented.
        if (!supports(MlsForkRecoveryPlan.Reboot)) return MlsForkRecoveryOutcome.Failed
        return recover(
            accountId = accountId,
            deviceId = deviceId,
            conversationId = conversationId,
            requiredDevices = emptySet(),
            reboot = true,
        )
    }

    private suspend fun recover(
        accountId: String,
        deviceId: String,
        conversationId: String,
        requiredDevices: Set<Pair<String, String>>,
        reboot: Boolean,
    ): MlsForkRecoveryOutcome {
        val groupIdText = when (val result = source.loadOrCreateGroupId(conversationId)) {
            is AppResult.Success -> result.data.takeIf { it.isNotBlank() }
            is AppResult.Failure -> null
        } ?: run {
            log.w { "[MLS-DIAG] fork recovery stopped stage=group_id code=${MlsFailureCode.RemoteRefused.value}" }
            return MlsForkRecoveryOutcome.Failed
        }
        val groupId = try {
            groupIdBase64.decode(groupIdText)
        } catch (_: IllegalArgumentException) {
            log.w { "[MLS-DIAG] fork recovery stopped stage=group_id_decode code=${MlsFailureCode.InvalidInput.value}" }
            return MlsForkRecoveryOutcome.Failed
        }
        if (groupId.isEmpty() || groupId.size > 255) {
            groupId.fill(0)
            log.w { "[MLS-DIAG] fork recovery stopped stage=group_id_validation code=${MlsFailureCode.InvalidInput.value}" }
            return MlsForkRecoveryOutcome.Failed
        }
        var rebootGroupId: ByteArray? = null
        var stagedGroup: MlsNativeGroupLifecycle? = null
        try {
            val packageBytes = selectRecoveryKeyPackages(conversationId, deviceId, requiredDevices, reboot)
            if (packageBytes.isEmpty()) return MlsForkRecoveryOutcome.Failed
            if (reboot) rebootGroupId = Random.Default.nextBytes(REBOOT_GROUP_ID_BYTES)
            val staged = try {
                if (rebootGroupId != null) {
                    native.rebootForkGroup(accountId, deviceId, groupId, rebootGroupId, packageBytes)
                } else {
                    native.readdForkGroup(accountId, deviceId, groupId, packageBytes)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            } finally {
                packageBytes.forEach { it.fill(0) }
            }
            if (staged == null) {
                log.w { "[MLS-DIAG] fork recovery stopped stage=native_staging code=${MlsFailureCode.ProviderUnavailable.value}" }
                return MlsForkRecoveryOutcome.Failed
            }
            stagedGroup = staged
            return flushStagedForkCommit(
                accountId = accountId,
                deviceId = deviceId,
                conversationId = conversationId,
                groupIdText = groupIdText,
                rebootGroupId = rebootGroupId,
                staged = staged,
            )
        } finally {
            stagedGroup?.clear()
            groupId.fill(0)
            rebootGroupId?.fill(0)
        }
    }

    /**
     * Exactly the fresh packages the plan needs: one per named divergent device for `readd`, or
     * every other device's package for `reboot`. Coverage fails closed — a device the plan names
     * but whose mailbox cannot supply a decodable package fails the attempt instead of silently
     * dropping that leaf from the group.
     */
    private suspend fun selectRecoveryKeyPackages(
        conversationId: String,
        deviceId: String,
        requiredDevices: Set<Pair<String, String>>,
        reboot: Boolean,
    ): List<ByteArray> {
        val packageRows = when (val result = source.loadKeyPackages(conversationId)) {
            is AppResult.Success -> result.data
            is AppResult.Failure -> {
                log.w { "[MLS-DIAG] fork recovery stopped stage=key_packages code=${MlsFailureCode.RemoteRefused.value}" }
                return emptyList()
            }
        }
        val required = requiredDevices.filter { it.second != deviceId }.toSet()
        if (!reboot && required.isEmpty()) {
            log.w { "[MLS-DIAG] fork recovery stopped stage=key_package_coverage code=${MlsFailureCode.KeyPackageUnavailable.value}" }
            return emptyList()
        }
        val rowsByDevice = packageRows
            .filter { row ->
                row.deviceId != deviceId && (reboot || (row.accountId to row.deviceId) in required)
            }
            .distinctBy { it.accountId to it.deviceId }
            .associateBy { it.accountId to it.deviceId }
        if (!reboot && required.any { it !in rowsByDevice }) {
            log.w { "[MLS-DIAG] fork recovery stopped stage=key_package_coverage code=${MlsFailureCode.KeyPackageUnavailable.value}" }
            return emptyList()
        }
        if (rowsByDevice.isEmpty()) {
            log.w { "[MLS-DIAG] fork recovery stopped stage=key_package_coverage code=${MlsFailureCode.KeyPackageUnavailable.value}" }
            return emptyList()
        }
        val decoded = mutableListOf<ByteArray>()
        for (row in rowsByDevice.values) {
            try {
                decoded += transportBase64.decode(row.keyPackage)
            } catch (_: IllegalArgumentException) {
                log.w { "[MLS-DIAG] fork recovery stopped stage=key_package_decode code=${MlsFailureCode.InvalidInput.value}" }
                decoded.forEach { it.fill(0) }
                return emptyList()
            }
        }
        return decoded
    }

    /**
     * The receipt-then-flush half shared by both helpers: claim exactly what native staged, require
     * the DS receipt to match it under the same rules the membership path uses, and only then
     * flush the staged provider writes. A failed or mismatched response can be an unknown outcome;
     * keep the native staging in memory and leave the durable retry barrier set. This is not a
     * durable staging journal: a process restart loses the candidate and remains blocked.
     * Reboot is disabled before this method until its atomic server protocol is implemented.
     */
    private suspend fun flushStagedForkCommit(
        accountId: String,
        deviceId: String,
        conversationId: String,
        groupIdText: String,
        rebootGroupId: ByteArray?,
        staged: MlsNativeGroupLifecycle,
    ): MlsForkRecoveryOutcome {
        if (
            staged.epoch < 1 ||
            staged.commit.isEmpty() ||
            staged.commitHash.size != 32 ||
            staged.welcomes.size != 1 ||
            staged.selectedKeyPackages.size > 64
        ) {
            log.w { "[MLS-DIAG] fork recovery stopped stage=commit_shape code=${MlsFailureCode.InvalidInput.value}" }
            native.discardGroup(staged.operationId)
            return MlsForkRecoveryOutcome.Failed
        }
        // Reboot is currently unavailable. This legacy staging shape cannot by itself provide
        // atomic rotation or generation-aware delivery and must be redesigned before enabling it.
        val receiptGroupId = rebootGroupId?.let { Base64.Default.encode(it) } ?: groupIdText
        val localHash = staged.commitHash.copyOf()
        try {
            val receipt = when (
                val result = source.acceptGroupCommit(
                    conversationId = conversationId,
                    groupId = receiptGroupId,
                    epoch = staged.epoch,
                    commit = transportBase64.encode(staged.commit),
                    commitHash = localHash.toLowerHex(),
                    welcome = transportBase64.encode(staged.welcomes.first()),
                    senderDeviceId = deviceId,
                    keyPackages = staged.selectedKeyPackages.map { transportBase64.encode(it) },
                )
            ) {
                is AppResult.Success -> result.data
                is AppResult.Failure -> {
                    log.w { "[MLS-DIAG] fork recovery stopped stage=ds_receipt_unknown code=${MlsFailureCode.ConfirmationUnknown.value}" }
                    return MlsForkRecoveryOutcome.Uncertain
                }
            }
            if (
                receipt.groupId != receiptGroupId ||
                receipt.epoch != staged.epoch ||
                receipt.claimedPriorEpoch != staged.epoch - 1 ||
                receipt.commitSeq < 1 ||
                receipt.supersedesSeq != null ||
                receipt.acceptedAt.isBlank() ||
                !receipt.commitHash.equals(localHash.toLowerHex(), ignoreCase = true)
            ) {
                log.w { "[MLS-DIAG] fork recovery stopped stage=receipt_mismatch code=${MlsFailureCode.ForkSuspected.value}" }
                return MlsForkRecoveryOutcome.Uncertain
            }
            val committed = native.commitGroup(
                operationId = staged.operationId,
                acceptedEpoch = receipt.epoch,
                acceptedCommitHash = localHash.copyOf(),
            )
            if (!committed) {
                // The DS accepted the claim but the provider refused the flush. The membership
                // path keeps such an accepted commit pending for a later retry; fork recovery
                // has no retry store, so the attempt fails closed instead.
                log.w { "[MLS-DIAG] fork recovery stopped stage=accepted_commit_flush code=${MlsFailureCode.ProviderUnavailable.value}" }
                return MlsForkRecoveryOutcome.Uncertain
            }
            return MlsForkRecoveryOutcome.Recovered
        } finally {
            localHash.fill(0)
        }
    }
}

/** Opaque reboot group ids are 128 transport-level bits, matching the DS's own id shape. */
private const val REBOOT_GROUP_ID_BYTES = 16

private const val LOWER_HEX_DIGITS = "0123456789abcdef"

private fun ByteArray.toLowerHex(): String = buildString(size * 2) {
    for (byte in this@toLowerHex) {
        val value = byte.toInt() and 0xFF
        append(LOWER_HEX_DIGITS[value ushr 4])
        append(LOWER_HEX_DIGITS[value and 0x0F])
    }
}

internal sealed interface MlsForkRecoveryResult {
    /** No recorded suspicion for this conversation; nothing was attempted. */
    data object NotSuspected : MlsForkRecoveryResult

    /** The helper reported success and the suspicion was lifted. */
    data class Recovered(val plan: MlsForkRecoveryPlan) : MlsForkRecoveryResult

    /** The helper failed before submission. [attemptsStarted] counts this attempt. */
    data class Failed(val plan: MlsForkRecoveryPlan, val attemptsStarted: Int) : MlsForkRecoveryResult

    /** The attempt bound is spent: no further automatic or repeated attempt is made. */
    data object Stopped : MlsForkRecoveryResult

    /** Recovery is unavailable or may have an unresolved submitted operation; do not retry blindly. */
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
        // A previous process or RPC may have reached the DS. There is no durable candidate
        // journal/reconciliation yet, so even an apparently available helper cannot retry it.
        if (suspicion.recoveryInFlight) return@withLock MlsForkRecoveryResult.Unavailable
        val plan = MlsForkRecoveryPlanner.plan(suspicion)
        if (plan == MlsForkRecoveryPlan.Stop) {
            log.w { "[MLS-DIAG] fork recovery bound reached code=${MlsFailureCode.ForkSuspected.value}" }
            return@withLock MlsForkRecoveryResult.Stopped
        }
        if (!executor.supports(plan)) return@withLock MlsForkRecoveryResult.Unavailable
        val reserved = suspendRunCatching {
            suspicions.reserveRecoveryAttempt(deviceId, conversationId, MlsForkRecoveryAttemptLimit)
        }.getOrNull() ?: return@withLock MlsForkRecoveryResult.Unavailable

        val outcome = suspendRunCatching {
            when (plan) {
                is MlsForkRecoveryPlan.Readd -> executor.readd(accountId, deviceId, conversationId, plan.devices)
                MlsForkRecoveryPlan.Reboot -> executor.reboot(accountId, deviceId, conversationId)
                MlsForkRecoveryPlan.Stop -> MlsForkRecoveryOutcome.Failed
            }
        }.getOrDefault(MlsForkRecoveryOutcome.Uncertain)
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
                // Only a pre-submission failure may unlock the next bounded attempt.
                if (!suspendRunCatching {
                        suspicions.finishUnsubmittedAttempt(deviceId, conversationId, reserved)
                    }.getOrDefault(false)
                ) return@withLock MlsForkRecoveryResult.Unavailable
                log.w { "[MLS-DIAG] fork recovery attempt failed attempt=$reserved code=${MlsFailureCode.ForkSuspected.value}" }
                MlsForkRecoveryResult.Failed(plan, reserved)
            }
            MlsForkRecoveryOutcome.Uncertain -> {
                log.w { "[MLS-DIAG] fork recovery outcome uncertain code=${MlsFailureCode.ConfirmationUnknown.value}" }
                MlsForkRecoveryResult.Unavailable
            }
        }
    }
}
