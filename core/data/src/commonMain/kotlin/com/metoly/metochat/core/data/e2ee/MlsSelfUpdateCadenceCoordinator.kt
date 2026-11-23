@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.MlsProposalIntent
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * ADR 0078 §2 self-update cadence. The foreground hook calls [runDue] only after startup recovery is
 * ready. It checks every locally joined conversation and advances its durable schedule only after the
 * lifecycle returns success, which means the exact DS receipt was checked and native state was flushed.
 *
 * Newly joined groups are marked immediate by the lifecycle coordinator. This intentionally covers
 * last-resort joins conservatively even though the current directory RPC does not expose whether a
 * particular Welcome consumed a last-resort KeyPackage. The explicit suspected-compromise action on
 * the Devices screen requests all joined groups through [requestImmediateForJoinedGroups].
 */
internal interface MlsSelfUpdateRequest {
    /** Marks a trusted security event for immediate self-update on the next safe foreground pass. */
    suspend fun requestImmediate(conversationId: String): Boolean

    /** Marks every locally joined group and attempts each rotation immediately when recovery is ready. */
    suspend fun requestImmediateForJoinedGroups(): Boolean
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
                ?.filter { it.joinedEpoch != null }
                ?.map { it.conversationId }
                .orEmpty()
            val scheduled = schedules.schedules(deviceId).orEmpty().map { it.conversationId }
            val conversationIds = (joined + scheduled).distinct()
            val now = nowMillis().takeIf { it >= 0L } ?: return@withLock

            for (conversationId in conversationIds) {
                val state = schedules.schedule(deviceId, conversationId)
                val due = state == null || state.immediate || isDue(state.lastAcceptedAtMillis, now)
                if (!due) continue
                try {
                    // This typed intent is the production Kotlin caller; the lifecycle maps it to
                    // the native staged self-update operation and rejects unsupported intents.
                    val accepted = lifecycle.propose(
                        conversationId,
                        MlsProposalIntent.SelfUpdate,
                    )
                    if (accepted && !schedules.recordAccepted(deviceId, conversationId, now)) {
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
                ?.filter { it.joinedEpoch != null }
                ?.map { it.conversationId }
                ?.distinct()
                .orEmpty()
            if (joined.isEmpty()) return@withLock false
            val queued = mutableListOf<String>()
            var allQueued = true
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
                if (lifecycle.propose(conversationId, MlsProposalIntent.SelfUpdate)) {
                    schedules.recordAccepted(deviceId, conversationId, now)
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
