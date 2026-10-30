@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Untrusted server snapshot. Member identities and public keys must be independently pinned. */
@Serializable
public data class GroupKeySnapshotMemberDto(
    val epoch: Int,
    @SerialName("member_id") val memberId: String,
    @SerialName("public_key") val publicKey: String?,
)

/** One opaque key delivery addressed to a member; the private key itself is never sent. */
@Serializable
public data class GroupKeyDeliveryWriteDto(
    @SerialName("recipient_id") val recipientId: String,
    val ciphertext: String,
    val nonce: String,
    @SerialName("sender_key_id") val senderKeyId: String,
)

/** Untrusted delivery returned only to its recipient; opening and sender pin checks are required. */
@Serializable
public data class GroupKeyDeliveryDto(
    @SerialName("sender_id") val senderId: String,
    val ciphertext: String,
    val nonce: String,
    @SerialName("sender_key_id") val senderKeyId: String,
)

/**
 * Server-side rollout state of one group (ADR 0057). `enabled` is false for every group until the
 * cutover migration flips it; `epoch` is the current membership epoch.
 */
@Serializable
public data class GroupEncryptionStateDto(
    val enabled: Boolean,
    val epoch: Int,
)

/** RPC transport only; does not enable or authenticate group encryption (ADR 0057). */
public interface GroupKeyRemoteDataSource {
    /** Null member keys remain in the snapshot so a client can fail closed. */
    public suspend fun fetchSnapshot(groupId: String): List<GroupKeySnapshotMemberDto>

    /** Atomically publish one immutable delivery per member, including self. */
    public suspend fun publishDeliveries(groupId: String, epoch: Int, deliveries: List<GroupKeyDeliveryWriteDto>)

    /** Fetch only the current account's deliveries for an epoch. */
    public suspend fun fetchDeliveries(groupId: String, epoch: Int): List<GroupKeyDeliveryDto>

    /** Null when the group does not exist, is not a group, or is not one of the caller's. */
    public suspend fun fetchState(groupId: String): GroupEncryptionStateDto?
}
