@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.network.e2ee.MlsEpochCommitRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsEpochWelcomeDto
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Successor Welcome recovery for a new installation, even when its chat is not open.
 * A bad chat keeps its native receipt/remote envelope for the NEXT foreground pass, but does
 * not prevent independent chats from joining in this pass. This is not identity verification. */
internal class MlsEpochWelcomeReceiver(
    private val remote: MlsEpochCommitRemoteDataSource,
    private val native: MlsNativeEpochWelcomeStore,
    private val owner: LocalDataOwner,
    private val onNativeGroupJoined: (ownerId: String, conversationId: String) -> Unit = { _, _ -> },
) {
    private val scanLock = Mutex()

    /** The foreground worker and an opened chat use the SAME owner-bound native join and ACK
     * path. Do not race a one-time KeyPackage or an activation receipt across both callers. */
    suspend fun synchronize(ownerId: String, recipientDeviceId: String): Boolean =
        scanLock.withLock { scan(ownerId, recipientDeviceId) }

    private suspend fun scan(ownerId: String, recipientDeviceId: String): Boolean {
        if (owner.userId.value != ownerId || recipientDeviceId.isBlank()) return false
        var healthy = true
        val failedReceipts = mutableSetOf<MlsRotationReceipt>()
        // A timeout AFTER server ACK must not discard the durable native receipt. One failed
        // conversation must not strand receipts from another conversation or its later inbox.
        for (receipt in native.unacknowledgedEpochWelcomes(ownerId)) {
            currentCoroutineContext().ensureActive()
            if (owner.userId.value != ownerId) return false
            if (receipt.conversationId.isBlank() || receipt.commitId.isBlank()) {
                healthy = false
                continue
            }
            val acked = try {
                remote.acknowledgeWelcome(receipt.conversationId, receipt.commitId, recipientDeviceId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            if (owner.userId.value != ownerId) return false
            if (!acked) {
                healthy = false
                failedReceipts += receipt
                continue
            }
            // Keep the native receipt pending until activation is confirmed. If the author
            // ACK or another target is still missing, or the response is lost, the exact
            // native Welcome/SQL ACK is retried next foreground pass; no new group is minted.
            val activated = try {
                remote.activate(receipt.conversationId, receipt.commitId, recipientDeviceId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            if (owner.userId.value != ownerId) return false
            if (!activated) {
                healthy = false
                failedReceipts += receipt
                continue
            }
            try {
                native.markEpochWelcomeAcknowledged(ownerId, receipt)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                healthy = false
                failedReceipts += receipt
            }
            if (owner.userId.value != ownerId) return false
        }
        var beforeTime: Instant? = null
        var beforeId: String? = null
        while (true) {
            currentCoroutineContext().ensureActive()
            if (owner.userId.value != ownerId) return false
            val page = remote.welcomeInbox(recipientDeviceId, beforeTime, beforeId, PAGE_SIZE)
            if (owner.userId.value != ownerId) return false
            // Validate the ENTIRE untrusted keyset page before consuming a single-use package.
            if (page.size > PAGE_SIZE) return false
            var lastTime = beforeTime
            var lastId = beforeId
            for (row in page) {
                if (row.conversationId.isBlank() || row.commitId.isBlank() ||
                    row.acknowledgedAt != null ||
                    lastTime != null && (row.createdAt > lastTime ||
                        row.createdAt == lastTime && (lastId == null || row.commitId >= lastId))
                ) return false
                lastTime = row.createdAt
                lastId = row.commitId
            }
            for (row in page) {
                currentCoroutineContext().ensureActive()
                if (owner.userId.value != ownerId) return false
                val receipt = MlsRotationReceipt(row.conversationId, row.commitId)
                if (receipt in failedReceipts) continue // Do not retry a failed ACK twice in one pass.
                if (!isValid(row, ownerId, recipientDeviceId)) {
                    healthy = false
                    failedReceipts += receipt
                    continue
                }
                // The server has already cleared live leave consent on real re-invitation.
                // Only its durable, session-bound exit boundary can authorize native replacement;
                // a fresh device still joins normally without one. An unavailable RPC never
                // fabricates a boundary and the native old-group guard remains in force.
                val exit = try {
                    remote.rejoinExitBoundary(recipientDeviceId, row.conversationId,
                        row.commitId, row.packageRef)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                if (owner.userId.value != ownerId) return false
                val joined = try {
                    if (exit == null) native.acceptEpochWelcome(ownerId, recipientDeviceId, row)
                    else exit.fromEpoch > 0 && exit.fromMembershipRevision > 0 &&
                        native.acceptRejoinEpochWelcome(ownerId, recipientDeviceId, row, exit)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                }
                if (owner.userId.value != ownerId) return false
                if (!joined) {
                    healthy = false
                    failedReceipts += receipt
                    continue
                }
                // Native must have committed both the MLS group AND the exact retry receipt.
                // A server ACK or successful reopen alone is not durable join proof.
                val pending = try {
                    native.unacknowledgedEpochWelcomes(ownerId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    healthy = false
                    failedReceipts += receipt
                    continue
                }
                if (owner.userId.value != ownerId) return false
                if (receipt !in pending) {
                    healthy = false
                    failedReceipts += receipt
                    continue
                }
                // Notify the open timeline only after native persisted the exact join/receipt.
                // The timeline still verifies the live epoch and signed roster before reading.
                onNativeGroupJoined(ownerId, row.conversationId)
                val acked = try {
                    remote.acknowledgeWelcome(row.conversationId, row.commitId, recipientDeviceId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                }
                if (owner.userId.value != ownerId) return false
                if (!acked) {
                    healthy = false
                    failedReceipts += receipt
                    continue
                }
                val activated = try {
                    remote.activate(row.conversationId, row.commitId, recipientDeviceId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                }
                if (owner.userId.value != ownerId) return false
                if (!activated) {
                    healthy = false
                    failedReceipts += receipt
                    continue
                }
                try {
                    native.markEpochWelcomeAcknowledged(ownerId, receipt)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    healthy = false
                    failedReceipts += receipt
                }
                if (owner.userId.value != ownerId) return false
            }
            if (page.size < PAGE_SIZE) break
            // Cursor is only local to this pass. A failed native join/ACK is NOT persisted as
            // completed: a new foreground tick starts again from the first unacked envelope.
            beforeTime = lastTime
            beforeId = lastId
        }
        // Older app builds may have already ACKed this exact Welcome and cleared their native
        // retry marker while the original author was offline. They need their own verified
        // activation retry, not another author foreground or a new KeyPackage.
        return retryAcknowledgedTargetActivations(ownerId, recipientDeviceId, failedReceipts) && healthy
    }

    /** The hint is NOT evidence of native join, even if an older app already sent a server ACK.
     * Re-fetch the original targeted Welcome, re-open the exact native SQLCipher group, and
     * re-ACK before activation. A missing local KeyPackage/group or changed roster fails closed. */
    private suspend fun retryAcknowledgedTargetActivations(
        ownerId: String, recipientDeviceId: String, failedReceipts: Set<MlsRotationReceipt>,
    ): Boolean {
        var healthy = true
        var beforeTime: Instant? = null
        var beforeId: String? = null
        while (true) {
            currentCoroutineContext().ensureActive()
            if (owner.userId.value != ownerId) return false
            val page = remote.acknowledgedTargetActivationInbox(
                recipientDeviceId, beforeTime, beforeId, PAGE_SIZE,
            )
            if (owner.userId.value != ownerId || page.size > PAGE_SIZE) return false
            var lastTime = beforeTime
            var lastId = beforeId
            // Check the WHOLE untrusted page before any native re-accept/activation side effect.
            for (hint in page) {
                if (hint.conversationId.isBlank() || hint.commitId.isBlank() ||
                    lastTime != null && (hint.createdAt > lastTime ||
                        hint.createdAt == lastTime && (lastId == null || hint.commitId >= lastId))
                ) return false
                lastTime = hint.createdAt
                lastId = hint.commitId
            }
            for (hint in page) {
                currentCoroutineContext().ensureActive()
                if (owner.userId.value != ownerId) return false
                val receipt = MlsRotationReceipt(hint.conversationId, hint.commitId)
                if (receipt in failedReceipts) continue
                val row = try {
                    remote.welcome(hint.conversationId, hint.commitId, recipientDeviceId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                if (owner.userId.value != ownerId) return false
                if (row == null || row.acknowledgedAt == null ||
                    row.conversationId != hint.conversationId || row.commitId != hint.commitId ||
                    row.createdAt != hint.createdAt || !isValid(row, ownerId, recipientDeviceId)
                ) {
                    healthy = false
                    continue
                }
                val exit = try {
                    remote.rejoinExitBoundary(recipientDeviceId, row.conversationId,
                        row.commitId, row.packageRef)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                if (owner.userId.value != ownerId) return false
                val joined = try {
                    if (exit == null) native.acceptEpochWelcome(ownerId, recipientDeviceId, row)
                    else exit.fromEpoch > 0 && exit.fromMembershipRevision > 0 &&
                        native.acceptRejoinEpochWelcome(ownerId, recipientDeviceId, row, exit)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                }
                if (owner.userId.value != ownerId) return false
                if (!joined) {
                    healthy = false
                    continue
                }
                // An old build may already have cleared its marker; a newly accepted row
                // still has one. Native must be readable in either case before server calls.
                val pending = try {
                    native.unacknowledgedEpochWelcomes(ownerId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    healthy = false
                    continue
                }
                if (owner.userId.value != ownerId) return false
                if (receipt in pending) onNativeGroupJoined(ownerId, row.conversationId)
                val acked = try {
                    remote.acknowledgeWelcome(row.conversationId, row.commitId, recipientDeviceId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                }
                if (owner.userId.value != ownerId) return false
                if (!acked) {
                    healthy = false
                    continue
                }
                val activated = try {
                    remote.activate(row.conversationId, row.commitId, recipientDeviceId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                }
                if (owner.userId.value != ownerId) return false
                if (!activated) {
                    healthy = false
                    continue
                }
                if (receipt in pending) {
                    try {
                        native.markEpochWelcomeAcknowledged(ownerId, receipt)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        healthy = false
                    }
                    if (owner.userId.value != ownerId) return false
                }
            }
            if (page.size < PAGE_SIZE) return healthy
            beforeTime = lastTime
            beforeId = lastId
        }
    }

    private fun isValid(row: MlsEpochWelcomeDto, userId: String, deviceId: String): Boolean {
        if (row.commitId.isBlank() || row.conversationId.isBlank() || row.groupId.isBlank() ||
            row.packageRef.isBlank() || row.welcomeWire.isBlank() || row.deliveryOrder <= 0 ||
            row.fromEpoch < 1 || row.toEpoch != row.fromEpoch + 1 ||
            row.fromMembershipRevision <= 0 ||
            row.toMembershipRevision < row.fromMembershipRevision || row.wireVersion != 1 ||
            row.fromRoster.size !in 1..256 || row.toRoster.size !in 2..256 ||
            row.toRoster.count { it.userId == userId && it.deviceId == deviceId } != 1 ||
            row.fromRoster.any { it.userId == userId && it.deviceId == deviceId }
        ) return false
        val sender = row.fromRoster.singleOrNull {
            it.userId == row.senderId && it.deviceId == row.senderDeviceId
        } ?: return false
        // A device replacement can have the SAME or even a smaller total roster. Require an
        // actually added installation and an unchanged sender key, not a larger member count.
        return row.toRoster.any { it.userId == sender.userId && it.deviceId == sender.deviceId &&
            it.signatureKey == sender.signatureKey } &&
            row.toRoster.any { added -> row.fromRoster.none { previous ->
                previous.userId == added.userId && previous.deviceId == added.deviceId
            } }
    }

    private companion object {
        const val PAGE_SIZE = 50
    }
}
