@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.domain.device.MlsCommitRecoverySummary
import com.metoly.metochat.core.domain.device.MlsForkIncident
import com.metoly.metochat.core.domain.device.MlsForkRecoveryStatus
import com.metoly.metochat.core.domain.device.MlsForkRecoverySummary
import com.metoly.metochat.core.data.user.DeviceIdentity
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * ADR 0078 §2 self-update cadence. The foreground hook calls [runDue] only after startup recovery is
 * ready. It checks locally recorded candidates (not an authoritative roster) and advances its schedule only after the
 * lifecycle reports an applied self-update, meaning the exact DS receipt was checked and native state was flushed.
 * A divergent echo remains unresolved, and a previously staged update cannot clear a later immediate request.
 *
 * Newly joined groups are marked immediate by the lifecycle coordinator. This intentionally covers
 * last-resort joins conservatively even though the current directory RPC does not expose whether a
 * particular Welcome consumed a last-resort KeyPackage. The explicit suspected-compromise action on
 * the Devices screen requests all joined groups through [requestImmediateForJoinedGroups].
 */
internal interface MlsSelfUpdateRequest {
    /** Marks a trusted security event for immediate self-update on the next safe foreground pass. */
    suspend fun requestImmediate(conversationId: String): Boolean

    /** Marks recorded joined candidates; false also signals a full, potentially truncated ledger. */
    suspend fun requestImmediateForJoinedGroups(): Boolean

    /** Explicit user action; only locally rejected ordered candidates can cause a superseding Commit. */
    suspend fun recoverRejectedForJoinedGroups(): MlsCommitRecoverySummary = MlsCommitRecoverySummary(available = false, refused = 1)

    /** User-confirmed ADR 0078 §2 fork recovery for one conversation; unavailable where unwired. */
    suspend fun recoverMlsFork(conversationId: String): MlsForkRecoverySummary =
        MlsForkRecoverySummary(status = MlsForkRecoveryStatus.Unavailable)

    /** Returns persisted local fork-suspicion observations; null means the protected read failed. */
    suspend fun loadForkIncidents(): List<MlsForkIncident>? = null
}

internal class MlsSelfUpdateCadenceCoordinator(
    private val owner: LocalDataOwner,
    private val identity: DeviceIdentity,
    private val leafProcessing: MlsLeafProcessingStore,
    private val schedules: MlsSelfUpdateCadenceStore,
    private val startup: MlsReceiveRecoveryStartup,
    private val lifecycle: MlsOutgoingLifecycle,
    private val ioDispatcher: CoroutineDispatcher,
    private val nowMillis: () -> Long,
    /** ADR 0078 §2 fork recovery wired by Koin; null keeps the interface's unavailable default. */
    private val forkRecovery: MlsForkRecoveryCoordinator? = null,
) : MlsSelfUpdateRequest {
    private val mutex = Mutex()
    private val log = Logger.withTag("MlsLifecycle")

    suspend fun runDue() = withContext(ioDispatcher) {
        mutex.withLock {
            val accountId = owner.userId.value?.takeIf { it.isNotBlank() } ?: return@withLock
            val deviceId = try {
                identity.deviceInfo().deviceId
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@withLock
            }.takeIf { it.isNotBlank() } ?: return@withLock
            val ledger = leafProcessing.status(deviceId) as? MlsLeafProcessingStatus.Available
                ?: return@withLock
            val joined = ledger.record?.conversations
                ?.filter { it.joinedEpoch > 0L }
                ?.map { it.conversationId }
                .orEmpty()
            // A failed protected read is not an empty schedule. Do not mistake every joined
            // conversation for newly due and start updates without knowing its retry marker.
            val scheduled = schedules.schedules(deviceId) ?: return@withLock
            val scheduleByConversation = scheduled.associateBy { it.conversationId }
            val conversationIds = (joined + scheduleByConversation.keys).distinct()
            val now = nowMillis().takeIf { it >= 0L } ?: return@withLock

            for (conversationId in conversationIds) {
                val state = scheduleByConversation[conversationId]
                val due = state == null || state.immediate || isDue(state.lastAcceptedAtMillis, now)
                if (!due) continue
                try {
                    // The typed outcome separates an applied update from unresolved fork evidence.
                    val outcome = lifecycle.proposeSelfUpdate(conversationId)
                    if (outcome.selfUpdateApplied && !schedules.recordSelfUpdateOutcome(outcome, deviceId, conversationId, now)) {
                        log.w { "Self-update accepted but cadence timestamp could not be stored; it will retry" }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    log.w { "Scheduled self-update deferred code=${MlsFailureCode.ProviderUnavailable.value}" }
                }
            }
        }
    }

    /** Called by a trusted compromise-suspicion path; the next foreground pass retries until accepted. */
    override suspend fun loadForkIncidents(): List<MlsForkIncident>? = withContext(ioDispatcher) {
        if (owner.userId.value.isNullOrBlank()) return@withContext null
        val deviceId = deviceIdOrNull() ?: return@withContext null
        schedules.forkIncidents(deviceId)
    }

    override suspend fun requestImmediate(conversationId: String): Boolean = withContext(ioDispatcher) {
        mutex.withLock {
            if (owner.userId.value.isNullOrBlank()) return@withLock false
            val deviceId = deviceIdOrNull() ?: return@withLock false
            if (!schedules.requestImmediate(deviceId, conversationId)) return@withLock false
            attemptImmediate(deviceId, conversationId)
            true
        }
    }

    override suspend fun requestImmediateForJoinedGroups(): Boolean = withContext(ioDispatcher) {
        mutex.withLock {
            if (owner.userId.value.isNullOrBlank()) return@withLock false
            val deviceId = deviceIdOrNull() ?: return@withLock false
            val ledger = leafProcessing.status(deviceId) as? MlsLeafProcessingStatus.Available
                ?: return@withLock false
            val joined = ledger.record?.conversations
                ?.filter { it.joinedEpoch > 0L }
                ?.map { it.conversationId }
                ?.distinct()
                .orEmpty()
            if (joined.isEmpty()) return@withLock false
            val queued = mutableListOf<String>()
            // At capacity the bounded ledger may have already evicted joined groups. Attempt
            // known groups but do not report that all joined groups were queued.
            var allQueued = ledger.record?.let { record ->
                !record.mayBeTruncated && record.conversations.none { it.joinedEpoch <= 0L }
            } == true
            for (conversationId in joined) {
                if (schedules.requestImmediate(deviceId, conversationId)) {
                    queued += conversationId
                } else {
                    allQueued = false
                }
            }
            // Persist every marker first, then attempt all groups whose retry state is durable.
            for (conversationId in queued) attemptImmediate(deviceId, conversationId)
            allQueued
        }
    }

    /**
     * Manual recovery is deliberately not part of [runDue] or [attemptImmediate]. It replays each
     * locally joined group's log and supersedes only an event OpenMLS just rejected on this device.
     */
    override suspend fun recoverRejectedForJoinedGroups(): MlsCommitRecoverySummary =
        withContext(ioDispatcher) {
            mutex.withLock {
                if (owner.userId.value.isNullOrBlank()) {
                    return@withLock MlsCommitRecoverySummary(available = false, refused = 1)
                }
                val deviceId = deviceIdOrNull()
                    ?: return@withLock MlsCommitRecoverySummary(available = false, refused = 1)
                val ledger = leafProcessing.status(deviceId) as? MlsLeafProcessingStatus.Available
                    ?: return@withLock MlsCommitRecoverySummary(available = false, refused = 1)
                // Refuse the all-groups recovery scan when the bounded ledger may have evicted
                // candidates, or when local join evidence is missing; do not present a known
                // partial scan as a complete result. A smaller ledger still is not a roster proof.
                if (ledger.record == null || ledger.record.mayBeTruncated ||
                    ledger.record.conversations.any { it.joinedEpoch <= 0L }
                ) {
                    return@withLock MlsCommitRecoverySummary(available = false, refused = 1)
                }
                val conversations = ledger.record?.conversations
                    ?.filter { it.joinedEpoch > 0L }
                    ?.map { it.conversationId }
                    ?.distinct()
                    .orEmpty()
                if (conversations.isEmpty()) return@withLock MlsCommitRecoverySummary()
                val now = nowMillis().takeIf { it >= 0L }
                    ?: return@withLock MlsCommitRecoverySummary(
                        eligibleGroups = conversations.size,
                        refused = conversations.size,
                    )
                var recovered = 0
                var noRejectedCommit = 0
                var refused = 0
                for (conversationId in conversations) {
                    val result = startup.withReadyReceive {
                        lifecycle.recoverRejectedCommitAfterUserConfirmation(conversationId)
                    } ?: MlsRejectedCommitRecoveryResult.Refused
                    when (result) {
                        MlsRejectedCommitRecoveryResult.Recovered -> {
                            recovered++
                            if (!schedules.recordAccepted(deviceId, conversationId, now)) {
                                log.w { "Recovered MLS group but cadence timestamp was not recorded" }
                            }
                        }
                        MlsRejectedCommitRecoveryResult.RecoveredPending,
                        MlsRejectedCommitRecoveryResult.PendingRecoveryUnresolved -> {
                            if (result == MlsRejectedCommitRecoveryResult.RecoveredPending) recovered++ else refused++
                            if (!schedules.recordPendingAccepted(deviceId, conversationId, now)) {
                                log.w { "Pending recovery Commit was applied but cadence timestamp was not recorded" }
                            }
                        }
                        is MlsRejectedCommitRecoveryResult.DivergentAfterApply -> {
                            // The replacement may be applied without the group having converged.
                            refused++
                            if (result.recoveryCommitApplied) {
                                val recorded = if (result.pending) schedules.recordPendingAccepted(deviceId, conversationId, now)
                                else schedules.recordAccepted(deviceId, conversationId, now)
                                if (!recorded) log.w { "Applied recovery Commit with fork suspicion but cadence timestamp was not recorded" }
                            }
                        }
                        MlsRejectedCommitRecoveryResult.NoRejectedCommit -> noRejectedCommit++
                        MlsRejectedCommitRecoveryResult.Refused -> refused++
                    }
                }
                MlsCommitRecoverySummary(
                    eligibleGroups = conversations.size,
                    recovered = recovered,
                    noRejectedCommit = noRejectedCommit,
                    refused = refused,
                )
            }
        }

    /**
     * The Devices screen's explicit ADR 0078 §2 recovery action. An unwired collaborator reports
     * [MlsForkRecoveryStatus.Unavailable] rather than claiming a verdict; every other status is
     * the fork coordinator's measured result for this conversation.
     */
    override suspend fun recoverMlsFork(conversationId: String): MlsForkRecoverySummary {
        val coordinator = forkRecovery ?: return MlsForkRecoverySummary()
        return when (val result = coordinator.recoverAfterUserConfirmation(conversationId)) {
            MlsForkRecoveryResult.NotSuspected ->
                MlsForkRecoverySummary(status = MlsForkRecoveryStatus.NotSuspected)
            is MlsForkRecoveryResult.Recovered ->
                MlsForkRecoverySummary(status = MlsForkRecoveryStatus.Recovered)
            is MlsForkRecoveryResult.Failed -> MlsForkRecoverySummary(
                status = MlsForkRecoveryStatus.Failed,
                attemptsStarted = result.attemptsStarted,
            )
            MlsForkRecoveryResult.Stopped ->
                MlsForkRecoverySummary(status = MlsForkRecoveryStatus.Stopped)
            MlsForkRecoveryResult.Unavailable ->
                MlsForkRecoverySummary(status = MlsForkRecoveryStatus.Unavailable)
        }
    }

    private fun deviceIdOrNull(): String? = try {
        identity.deviceInfo().deviceId.takeIf { it.isNotBlank() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    /** Marker persistence is the success boundary; a refused attempt remains due for foreground retry. */
    private suspend fun attemptImmediate(deviceId: String, conversationId: String) {
        startup.withReadyReceive {
            val now = nowMillis().takeIf { it >= 0L } ?: return@withReadyReceive
            try {
                val outcome = lifecycle.proposeSelfUpdate(conversationId)
                if (outcome.selfUpdateApplied) {
                    schedules.recordSelfUpdateOutcome(outcome, deviceId, conversationId, now)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                log.w { "Immediate self-update deferred code=${MlsFailureCode.ProviderUnavailable.value}" }
            }
        }
    }

    private fun isDue(lastAcceptedAtMillis: Long?, now: Long): Boolean = when {
        lastAcceptedAtMillis == null -> true
        lastAcceptedAtMillis < 0L -> true
        now < lastAcceptedAtMillis -> true // clock rollback fails toward an early rotation, never a missed cadence
        else -> now - lastAcceptedAtMillis >= CADENCE_MILLIS
    }

    private companion object {
        const val CADENCE_MILLIS: Long = 7L * 24L * 60L * 60L * 1000L
    }
}

/** A previously staged self-update is not proof that a later security request has been satisfied. */
internal suspend fun MlsSelfUpdateCadenceStore.recordSelfUpdateOutcome(
    outcome: MlsSelfUpdateProposalResult,
    deviceId: String,
    conversationId: String,
    acceptedAtMillis: Long,
): Boolean = if (!outcome.selfUpdateApplied) {
    false
} else if (outcome is MlsSelfUpdateProposalResult.DivergentAfterApply && outcome.pending) {
    recordPendingAccepted(deviceId, conversationId, acceptedAtMillis)
} else {
    recordAccepted(deviceId, conversationId, acceptedAtMillis)
}
