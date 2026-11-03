@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.network.e2ee.MlsClaimedKeyPackageDto
import com.metoly.metochat.core.network.e2ee.MlsConversationStateDto
import com.metoly.metochat.core.network.e2ee.MlsEpochCommitEventDto
import com.metoly.metochat.core.network.e2ee.MlsPreparedEpochCommitDto
import com.metoly.metochat.core.network.e2ee.MlsWireRecipientDto
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A membership Commit changes the full MLS tree. A native reservation MUST precede any remote
 * single-use package claim. Only an exact published row permits its own pending Commit to merge;
 * other devices validate the previous member's signature and entire successor tree. These
 * checks authorize the MLS transition, NOT the real-world identity behind a first-seen signer. */
internal interface MlsNativeMembershipStore {
    suspend fun reserveMembership(
        ownerId: String, conversationId: String, commitId: String,
        state: MlsConversationStateDto, toRevision: Int, toRoster: List<MlsWireRecipientDto>,
    ): MlsReservedMembership

    suspend fun pendingMemberships(ownerId: String): List<MlsReservedMembership>
    suspend fun prepareMembership(
        ownerId: String, conversationId: String, claimed: List<MlsClaimedKeyPackageDto>,
    ): MlsProtectedMembership
    suspend fun loadPreparedMembership(ownerId: String, conversationId: String): MlsProtectedMembership?
    suspend fun applyMembership(ownerId: String, row: MlsEpochCommitEventDto): Boolean
    suspend fun unacknowledgedMemberships(ownerId: String): List<MlsRotationReceipt>
    suspend fun markMembershipAcknowledged(ownerId: String, receipt: MlsRotationReceipt)
    suspend fun markMembershipActivated(ownerId: String, receipt: MlsRotationReceipt)
}

@Serializable
internal data class MlsMembershipIntent(
    @SerialName("conversation_id") val conversationId: String,
    @SerialName("commit_id") val commitId: String,
    @SerialName("group_id") val groupId: String,
    @SerialName("from_epoch") val fromEpoch: Long,
    @SerialName("from_membership_revision") val fromMembershipRevision: Int,
    @SerialName("to_membership_revision") val toMembershipRevision: Int,
    @SerialName("to_roster") val toRoster: List<MlsWireRecipientDto>,
)

@Serializable
internal data class MlsReservedMembership(val ownerId: String, val intent: MlsMembershipIntent)

@Serializable
internal data class MlsProtectedMembership(val ownerId: String, val prepared: MlsPreparedEpochCommitDto)
