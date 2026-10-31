@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Public keys and device revisions frozen into one MLS epoch. Never a proof of identity. */
@Serializable
public data class MlsWireRecipientDto(
    @SerialName("user_id") val userId: String,
    val revision: Long,
    @SerialName("device_id") val deviceId: String?,
    @SerialName("signature_key") val signatureKey: String?,
    @SerialName("credential_identity") val credentialIdentity: String?,
)

/** Privileged, server-authoritative mode. A null answer is NOT permission to send plaintext. */
@Serializable
public data class MlsConversationStateDto(
    val enabled: Boolean,
    @SerialName("group_id") val groupId: String,
    val epoch: Long,
    @SerialName("membership_revision") val membershipRevision: Int,
)

/**
 * The EXACT previously prepared MLS application wire. Its local ratchet, immutable outbox and
 * encrypted history must have committed atomically in a native store BEFORE the RPC is called.
 * No application code may construct this from a draft or store plaintext in the Room outbox.
 */
@Serializable
public data class MlsPreparedWireDto(
    val conversationId: String,
    val clientId: String,
    val senderDeviceId: String,
    val groupId: String,
    val epoch: Long,
    val membershipRevision: Int,
    val wireVersion: Int,
    val roster: List<MlsWireRecipientDto>,
    val wire: String,
)

/** Opaque wire returned by the relay; native OpenMLS must authenticate before displaying. */
@Serializable
public data class MlsApplicationMessageDto(
    val id: String,
    @SerialName("conversation_id") val conversationId: String,
    @SerialName("sender_id") val senderId: String,
    @SerialName("sender_device_id") val senderDeviceId: String,
    @SerialName("client_id") val clientId: String,
    @SerialName("group_id") val groupId: String,
    val epoch: Long,
    @SerialName("membership_revision") val membershipRevision: Int,
    @SerialName("wire_version") val wireVersion: Int,
    val wire: String,
    val roster: List<MlsWireRecipientDto>,
    @SerialName("created_at") val createdAt: String,
)

/**
 * MLS application-message relay only. It cannot bootstrap a group, verify an MLS wire, manage
 * native ratchets or permit plaintext fallback. An enabled answer without a native store must
 * STOP sending. Recipients must parse the wire with the locally pinned device identities.
 */
public interface MlsApplicationRemoteDataSource {
    /** Null = no activated session row; never interpret a failed request as null. */
    public suspend fun state(conversationId: String): MlsConversationStateDto?

    /** Retries use EXACT persisted bytes and identifiers; a changed wire is refused by SQL. */
    public suspend fun send(prepared: MlsPreparedWireDto): MlsApplicationMessageDto

    /** Owner-scoped confirmation of a lost send response without producing a second wire. */
    public suspend fun confirm(conversationId: String, clientId: String): MlsApplicationMessageDto?

    /** Paginated opaque feed; the native receiver must check signer, group, epoch and replay. */
    public suspend fun fetch(
        conversationId: String,
        beforeCreatedAt: String? = null,
        beforeId: String? = null,
        limit: Int = 50,
    ): List<MlsApplicationMessageDto>
}
