@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.conversation.dto

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import kotlin.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * Row returned by the direct- or group-conversation list RPC.
 *
 * The `last_message_*` columns come from a `left join`: a conversation with no visible message
 * (a chat just created, or re-opened after "delete chat" cleared it) has them all `null` —
 * including the attachment count, hence nullable here rather than an `Int` default, which does not
 * absorb an explicit JSON `null`.
 */
@Serializable
public data class ConversationPreviewDto(
    @SerialName("conversation_id") val conversationId: String,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("created_at") val createdAt: Instant,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("last_message_at") val lastMessageAt: Instant? = null,
    @SerialName("peer_id") val peerId: String? = null,
    @SerialName("peer_username") val peerUsername: String? = null,
    @SerialName("peer_display_name") val peerDisplayName: String? = null,
    @SerialName("peer_avatar_url") val peerAvatarUrl: String? = null,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("peer_last_read_at") val peerLastReadAt: Instant? = null,
    /** Joined from the current-member MLS direct peer cursor RPC, never from list JSON. */
    @Transient val peerMlsReadDeliveryOrder: Long? = null,
    @Transient val peerMlsJoinDeliveryOrder: Long? = null,
    @SerialName("last_message_id") val lastMessageId: String? = null,
    @SerialName("last_message_sender_id") val lastMessageSenderId: String? = null,
    @SerialName("last_message_kind") val lastMessageKind: String? = null,
    @SerialName("last_message_body") val lastMessageBody: String? = null,
    /**
     * The sealed newest message (ADR 0048 §2.10): [lastMessageBody] is `null` for it, and these
     * four columns are what the client needs to open it locally. All of them are `null` for a
     * plaintext conversation — and a server that does not know them omits them.
     */
    @SerialName("last_message_ciphertext") val lastMessageCiphertext: String? = null,
    @SerialName("last_message_nonce") val lastMessageNonce: String? = null,
    @SerialName("last_message_sender_key_id") val lastMessageSenderKeyId: String? = null,
    /** The client id of a sealed newest message; a group payload is bound to it (ADR 0057). */
    @SerialName("last_message_client_id") val lastMessageClientId: String? = null,
    /** The group signature over the newest ciphertext; `null` for a direct sealed row. */
    @SerialName("last_message_signature") val lastMessageSignature: String? = null,
    /** The membership epoch of the newest message's group key; `null` for a direct sealed row. */
    @SerialName("last_message_group_epoch") val lastMessageGroupEpoch: Int? = null,
    @SerialName("last_message_is_encrypted") val lastMessageIsEncrypted: Boolean = false,
    @SerialName("last_message_attachment_count") val lastMessageAttachmentCount: Int? = null,
    @SerialName("last_message_file_name") val lastMessageFileName: String? = null,
    @SerialName("last_message_duration_ms") val lastMessageDurationMs: Long? = null,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("last_message_created_at") val lastMessageCreatedAt: Instant? = null,
    @SerialName("unread_count") val unreadCount: Int = 0,
    @SerialName("last_message_deleted") val lastMessageDeleted: Boolean = false,
    @SerialName("conversation_kind") val conversationKind: String = "direct",
    @SerialName("conversation_title") val conversationTitle: String? = null,
    @SerialName("current_user_role") val currentUserRole: String? = null,
    @SerialName("group_photo_path") val groupPhotoPath: String? = null,
    @SerialName("participants") val participants: List<ConversationParticipantDto> = emptyList(),
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("muted_until") val mutedUntil: Instant? = null,
    /** When the signed-in user pinned the chat; `null` when it is not pinned (ADR 0032). */
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("pinned_at") val pinnedAt: Instant? = null,
    /** When the signed-in user archived the chat; `null` when it is not archived (ADR 0033). */
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("archived_at") val archivedAt: Instant? = null,
    /**
     * Whether the newest visible message calls the signed-in user by name (ADR 0040). The in-app
     * banner needs it for the same override the push applies; an older server omits the key, which
     * decodes to `false` like every other added column.
     */
    @SerialName("last_message_mentions_me") val lastMessageMentionsMe: Boolean = false,
)
