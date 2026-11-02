@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.network.e2ee.MlsConversationStateDto
import com.metoly.metochat.core.network.e2ee.MlsEpochCommitEventDto
import com.metoly.metochat.core.network.e2ee.MlsPreparedEpochCommitDto
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Same owner-bound SQLCipher/OpenMLS handle as application sends and initial Welcome. This
 * narrow interface accepts ONLY same-roster rotations; [MlsNativeMembershipStore] handles
 * changed rosters and [MlsNativeEpochWelcomeStore] handles a new installation's successor join.
 * A server receipt must never satisfy independent verification. */
internal interface MlsNativeEpochStore {
    /** Native commits the pending MLS state and immutable retry wire before any publication. */
    suspend fun prepareRotation(ownerId: String, conversationId: String, commitId: String,
        state: MlsConversationStateDto): MlsProtectedRotation

    /** Lost native/relay responses are recovered from SQLCipher, not by creating a new Commit. */
    suspend fun pendingRotations(ownerId: String): List<MlsProtectedRotation>

    /** Verify signed previous-epoch Commit (or byte-for-byte own pending Commit), merge the MLS
     * ratchet and advance the shared application/Commit cursor in one native transaction. */
    suspend fun applyRotation(ownerId: String, row: MlsEpochCommitEventDto): Boolean

    /** ACK only after [applyRotation] persisted; retry any lost ACK without rewinding cursor. */
    suspend fun unacknowledgedRotations(ownerId: String): List<MlsRotationReceipt>
    suspend fun markRotationAcknowledged(ownerId: String, receipt: MlsRotationReceipt)

    /** Local retry marker, never a trust decision. The caller verifies exact relay activation. */
    suspend fun markRotationActivated(ownerId: String, receipt: MlsRotationReceipt)
}

@Serializable
internal data class MlsProtectedRotation(val ownerId: String, val prepared: MlsPreparedEpochCommitDto)

@Serializable
internal data class MlsRotationReceipt(
    @SerialName("conversation_id") val conversationId: String,
    @SerialName("commit_id") val commitId: String,
)
