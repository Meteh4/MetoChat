@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.network.e2ee.MlsInitialWelcomeRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsReceivedWelcomeDto
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException

/**
 * A server Welcome is *not* a joined group. Only a native, owner-bound, durably re-opened
 * and MLS-authenticated group can produce an ack. First-observed signer pins are NOT
 * independently authenticated against the person's identity. No untrusted Welcome bytes enter
 * the message cache. Missing native enrollment fails closed; a receipt never authorizes sends.
 */
internal class MlsInitialWelcomeReceiver(
    private val remote: MlsInitialWelcomeRemoteDataSource,
    private val native: MlsNativeInitialGroupStore,
    private val owner: LocalDataOwner,
    private val onNativeGroupJoined: (ownerId: String, conversationId: String) -> Unit = { _, _ -> },
) {
    suspend fun receive(conversationId: String, recipientDeviceId: String): MlsInitialJoinOutcome {
        val userId = owner.userId.value ?: return MlsInitialJoinOutcome.SessionChanged
        val welcome = try {
            remote.fetch(conversationId, recipientDeviceId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsInitialJoinOutcome.RemoteUnavailable
        } ?: return MlsInitialJoinOutcome.NoWelcome
        return accept(userId, recipientDeviceId, welcome, conversationId)
    }

    /** One bounded, untrusted server page. A failed Welcome stays unacknowledged and will
     * reappear on the NEXT pass (whose cursor always starts at null); independent chats on
     * this pass can still join. Reject malformed page order BEFORE any native side effects. */
    suspend fun receiveInboxPage(
        recipientDeviceId: String,
        beforeCreatedAt: Instant? = null,
        beforeConversationId: String? = null,
        limit: Int = 50,
    ): MlsWelcomeInboxPage {
        val userId = owner.userId.value ?: return MlsWelcomeInboxPage(0, stoppedOn = MlsInitialJoinOutcome.SessionChanged)
        if (limit !in 1..100 || (beforeCreatedAt == null) != (beforeConversationId == null)) {
            return MlsWelcomeInboxPage(0, stoppedOn = MlsInitialJoinOutcome.InvalidEnvelope)
        }
        val rows = try {
            remote.fetchInbox(recipientDeviceId, beforeCreatedAt, beforeConversationId, limit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsWelcomeInboxPage(0, stoppedOn = MlsInitialJoinOutcome.RemoteUnavailable)
        }
        if (owner.userId.value != userId) {
            return MlsWelcomeInboxPage(0, stoppedOn = MlsInitialJoinOutcome.SessionChanged)
        }
        if (rows.size > limit) return MlsWelcomeInboxPage(0, stoppedOn = MlsInitialJoinOutcome.InvalidEnvelope)
        var lastTime = beforeCreatedAt
        var lastId = beforeConversationId
        for (row in rows) {
            if (row.conversationId.isBlank() || lastTime != null &&
                (row.createdAt > lastTime || row.createdAt == lastTime &&
                    row.conversationId >= lastId.orEmpty())) {
                return MlsWelcomeInboxPage(0, stoppedOn = MlsInitialJoinOutcome.InvalidEnvelope)
            }
            lastTime = row.createdAt
            lastId = row.conversationId
        }
        var acknowledged = 0
        var firstFailure: MlsInitialJoinOutcome? = null
        for (row in rows) {
            when (val outcome = accept(userId, recipientDeviceId, row, row.conversationId)) {
                is MlsInitialJoinOutcome.Acknowledged -> acknowledged++
                MlsInitialJoinOutcome.SessionChanged ->
                    return MlsWelcomeInboxPage(acknowledged, stoppedOn = outcome)
                else -> if (firstFailure == null) firstFailure = outcome
            }
            if (owner.userId.value != userId) {
                return MlsWelcomeInboxPage(acknowledged, stoppedOn = MlsInitialJoinOutcome.SessionChanged)
            }
        }
        // A full page's cursor is EPHEMERAL for this foreground pass. It advances past a bad
        // row only to try other chats now; the next pass restarts at the first unacknowledged row.
        val last = rows.lastOrNull()?.takeIf { rows.size == limit }
        return MlsWelcomeInboxPage(acknowledged, last?.createdAt, last?.conversationId, firstFailure)
    }

    private suspend fun accept(
        userId: String, recipientDeviceId: String,
        envelope: MlsReceivedWelcomeDto, conversationId: String,
    ): MlsInitialJoinOutcome {
        if (owner.userId.value != userId) return MlsInitialJoinOutcome.SessionChanged
        if (!validEnvelope(envelope, conversationId, userId, recipientDeviceId)) {
            return MlsInitialJoinOutcome.InvalidEnvelope
        }
        val joined = try {
            native.acceptInitial(userId, recipientDeviceId, envelope)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsInitialJoinOutcome.NativeStoreUnavailable
        }
        if (owner.userId.value != userId) return MlsInitialJoinOutcome.SessionChanged
        if (!joined) return MlsInitialJoinOutcome.NativeRejected
        // This is a local refresh hint, never authorization to show a server preview.
        onNativeGroupJoined(userId, conversationId)
        val acknowledged = try {
            remote.acknowledge(envelope.conversationId, envelope.bootstrapId, recipientDeviceId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsInitialJoinOutcome.ReceiptPending(envelope.conversationId)
        }
        if (owner.userId.value != userId) return MlsInitialJoinOutcome.SessionChanged
        return if (acknowledged) MlsInitialJoinOutcome.Acknowledged(envelope.conversationId)
        else MlsInitialJoinOutcome.ReceiptPending(envelope.conversationId)
    }

    private fun validEnvelope(
        row: MlsReceivedWelcomeDto, conversationId: String, userId: String, deviceId: String,
    ): Boolean {
        if (row.conversationId != conversationId || row.bootstrapId.isBlank() ||
            row.groupId.isBlank() || row.epoch != 1L || row.membershipRevision <= 0 ||
            row.wireVersion != 1 || row.welcomeWire.isBlank() || row.packageRef.isBlank() ||
            row.senderId.isBlank() || row.senderDeviceId.isBlank() ||
            row.roster.size !in 2..256 || row.recipients.size != row.roster.size - 1
        ) return false
        val members = row.roster.map { member ->
            if (member.deviceId.isNullOrBlank() || member.signatureKey.isNullOrBlank() ||
                member.credentialIdentity != "metochat:mls:v1:${member.userId}:${member.deviceId}"
            ) return false
            member.userId to member.deviceId
        }
        if (members.size != members.distinct().size ||
            members.count { it == (row.senderId to row.senderDeviceId) } != 1 ||
            members.count { it == (userId to deviceId) } != 1 ||
            row.senderId == userId && row.senderDeviceId == deviceId
        ) return false
        val recipientIds = row.recipients.map { it.userId to it.deviceId }
        val self = row.recipients.singleOrNull { it.userId == userId && it.deviceId == deviceId }
        return recipientIds.size == recipientIds.distinct().size &&
            recipientIds.toSet() == members.filterNot { it == (row.senderId to row.senderDeviceId) }.toSet() &&
            self?.packageRef == row.packageRef && row.recipients.all { it.packageRef.isNotBlank() } &&
            row.recipients.map { it.packageRef }.distinct().size == row.recipients.size
    }
}
