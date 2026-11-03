@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.network.e2ee.MlsApplicationRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsConversationStateDto
import com.metoly.metochat.core.network.e2ee.MlsWireRecipientDto
import kotlinx.coroutines.CancellationException

/** A read-only match, NOT an authorization token. A server can change after this read. */
internal data class MlsComparisonStatus(val compared: Int, val required: Int)

/** Match the ENTIRE installed roster, including another device of the same account. A relay
 * flag, group ID or directory response never verifies a person's identity: this compares a
 * signed native tree to active transport state, not to an independent source. */
internal object MlsDeviceRosterComparison {
    fun compare(
        ownerId: String, local: MlsNativeComparisonSnapshot, live: MlsConversationStateDto,
    ): MlsComparisonStatus? {
        if (!live.enabled || live.transitionPending ||
            local.groupId.isBlank() || local.groupId != live.groupId ||
            local.epoch <= 0 || local.epoch != live.epoch ||
            local.membershipRevision <= 0 || local.membershipRevision != live.membershipRevision ||
            local.roster.size !in 1..256 || local.checked.size != local.roster.size ||
            local.roster.size != live.roster.size) return null
        val ids = local.roster.map { it.userId to it.deviceId }
        val ownIndex = ids.indexOf(ownerId to local.ownDeviceId)
        if (ids.distinct().size != ids.size || ownIndex < 0 || local.checked[ownIndex] ||
            local.roster.any { it.signatureKey.isNullOrBlank() || it.credentialIdentity.isNullOrBlank() } ||
            live.roster.map { it.userId to it.deviceId }.distinct().size != live.roster.size)
            return null
        val byIdentity = compareBy<MlsWireRecipientDto>({ it.userId }, { it.deviceId.orEmpty() })
        if (live.roster.sortedWith(byIdentity) != local.roster.sortedWith(byIdentity)) return null
        return MlsComparisonStatus(compared = local.checked.count { it }, required = ids.size - 1)
    }
}

/** Product send guard for new native ratchets, media preflight and committed-wire retries.
 * A freshly reopened, owner-bound signed MLS tree must agree exactly with the active relay
 * roster/epoch before each operation. This does NOT authenticate first-observed signers against
 * an independent source. The native ratchet repeats the exact state check in its transaction. */
internal class MlsSendPolicy(
    private val native: MlsNativeIdentityStore,
    private val remote: MlsApplicationRemoteDataSource,
    private val owner: LocalDataOwner,
) {
    suspend fun canSend(ownerId: String, conversationId: String): Boolean {
        if (owner.userId.value != ownerId || conversationId.isBlank()) return false
        return try {
            val live = remote.state(conversationId) ?: return false
            matchesLiveState(ownerId, conversationId, live)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }

    /** Bind an already-read state to a fresh native snapshot, without another relay request.
     * Used for the coordinator's SECOND state read before media upload or a sender ratchet. */
    suspend fun matchesLiveState(
        ownerId: String, conversationId: String, live: MlsConversationStateDto,
    ): Boolean {
        if (owner.userId.value != ownerId || conversationId.isBlank()) return false
        return try {
            val local = native.localComparisonSnapshot(ownerId, conversationId)
            if (owner.userId.value != ownerId) return false
            if (MlsDeviceRosterComparison.compare(ownerId, local, live) == null) return false
            // The native outbox serializes its canonical signed order. Reject even a relay-only
            // reordering BEFORE committing a wire, rather than stranding an unsendable ratchet.
            local.roster == live.roster && owner.userId.value == ownerId
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }
}
