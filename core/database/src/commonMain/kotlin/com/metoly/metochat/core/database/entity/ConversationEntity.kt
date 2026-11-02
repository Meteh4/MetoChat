@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import kotlinx.serialization.Serializable

/**
 * A cached conversation of the signed-in user (one row returned by a chat-list RPC).
 *
 * Direct conversations use the `peer_*` columns. Group conversations use `title`, `current_user_role`
 * and `participants_json`; unused columns are `null`. Instants are stored as microseconds since the
 * epoch, the precision of Postgres `timestamptz`.
 */
@Serializable
@Entity(
    tableName = "conversations",
    indices = [Index(value = ["last_activity_micros", "id"])],
)
public data class ConversationEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "last_activity_micros")
    val lastActivityMicros: Long,
    @ColumnInfo(name = "peer_id")
    val peerId: String?,
    @ColumnInfo(name = "peer_username")
    val peerUsername: String?,
    @ColumnInfo(name = "peer_display_name")
    val peerDisplayName: String?,
    @ColumnInfo(name = "peer_avatar_url")
    val peerAvatarUrl: String?,
    @ColumnInfo(name = "peer_last_read_micros")
    val peerLastReadMicros: Long?,
    /** Relay metadata only; nullable until the direct peer cursor RPC returns a matching row. */
    @ColumnInfo(name = "peer_mls_read_delivery_order")
    val peerMlsReadDeliveryOrder: Long? = null,
    @ColumnInfo(name = "peer_mls_join_delivery_order")
    val peerMlsJoinDeliveryOrder: Long? = null,
    @ColumnInfo(name = "unread_count")
    val unreadCount: Int,
    @ColumnInfo(name = "last_message_id")
    val lastMessageId: String?,
    @ColumnInfo(name = "last_message_sender_id")
    val lastMessageSenderId: String?,
    /** `public.message_kind` value. */
    @ColumnInfo(name = "last_message_kind")
    val lastMessageKind: String?,
    /** The plaintext body of the newest message; `null` when it is sealed (ADR 0048 §2.10). */
    @ColumnInfo(name = "last_message_text")
    val lastMessageText: String?,
    /**
     * The sealed preview of the newest message (ADR 0048 §2.10). A sealed row has no body, so the
     * ciphertext is cached here and opened on demand — the plaintext preview is never written to
     * the database, exactly like the sealed messages themselves: it lives in memory only.
     */
    @ColumnInfo(name = "last_message_ciphertext")
    val lastMessageCiphertext: String? = null,
    @ColumnInfo(name = "last_message_nonce")
    val lastMessageNonce: String? = null,
    @ColumnInfo(name = "last_message_sender_key_id")
    val lastMessageSenderKeyId: String? = null,
    /**
     * The message the sealed preview was bound to (ADR 0057). A group payload cannot be opened
     * without it; `null` for a direct sealed row, which is bound to its conversation alone.
     */
    @ColumnInfo(name = "last_message_client_id")
    val lastMessageClientId: String? = null,
    /** The group signature over [lastMessageCiphertext]; `null` for a direct sealed row. */
    @ColumnInfo(name = "last_message_signature")
    val lastMessageSignature: String? = null,
    /** The membership epoch of the group key that sealed the preview; `null` for a direct row. */
    @ColumnInfo(name = "last_message_group_epoch")
    val lastMessageGroupEpoch: Long? = null,
    @ColumnInfo(name = "last_message_is_encrypted", defaultValue = "0")
    val lastMessageIsEncrypted: Boolean = false,
    @ColumnInfo(name = "last_message_sent_micros")
    val lastMessageSentMicros: Long?,
    @ColumnInfo(name = "last_message_attachment_count")
    val lastMessageAttachmentCount: Int,
    @ColumnInfo(name = "last_message_file_name")
    val lastMessageFileName: String?,
    @ColumnInfo(name = "last_message_duration_ms")
    val lastMessageDurationMillis: Long?,
    /** Whether the newest message calls the signed-in user by name (ADR 0040); not drawn in the list. */
    @ColumnInfo(name = "last_message_mentions_me", defaultValue = "0")
    val lastMessageMentionsMe: Boolean = false,
    @ColumnInfo(name = "kind", defaultValue = "'direct'")
    val kind: String = "direct",
    @ColumnInfo(name = "title")
    val title: String? = null,
    @ColumnInfo(name = "current_user_role")
    val currentUserRole: String? = null,
    @ColumnInfo(name = "participants_json")
    val participantsJson: String? = null,
    @ColumnInfo(name = "group_photo_path")
    val groupPhotoPath: String? = null,
    /** Instant the user silenced this conversation until; `null` when it is not silenced. */
    @ColumnInfo(name = "muted_until_micros")
    val mutedUntilMicros: Long? = null,
    /** Instant the user pinned this conversation; `null` when it is not pinned (ADR 0032). */
    @ColumnInfo(name = "pinned_at_micros")
    val pinnedAtMicros: Long? = null,
    /**
     * Instant the user archived this conversation; `null` when it is not archived (ADR 0033). The
     * archived chats and the chat list are stored in this one table and told apart by this column.
     */
    @ColumnInfo(name = "archived_at_micros")
    val archivedAtMicros: Long? = null,
)
