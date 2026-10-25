@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import kotlinx.serialization.Serializable

/**
 * A cached stored message. The rows of one conversation always form a gap-free run of its
 * timeline (see `KeysetPager` in core:data), so they can be shown offline as they are.
 *
 * @property contentJson the `MessageContent` as JSON: its shape depends on the kind and it is only
 * ever read whole.
 * @property replyJson the quoted message (`ReplyPreview`) as JSON, `null` for a message that is not
 * a reply.
 * @property editedAtMicros when the text or caption was last edited, `null` if never.
 * @property reactionsJson the reactions (`List<MessageReaction>`) as JSON, `null` when there are none.
 * @property mentionsJson the group members the message calls by name (`List<UserId>`) as JSON,
 *   `null` when it mentions nobody (ADR 0040).
 */
@Serializable
@Entity(
    tableName = "messages",
    indices = [Index(value = ["conversation_id", "sent_at_micros", "id"])],
)
public data class MessageEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "conversation_id")
    val conversationId: String,
    @ColumnInfo(name = "sender_id")
    val senderId: String,
    @ColumnInfo(name = "client_id")
    val clientId: String,
    @ColumnInfo(name = "sent_at_micros")
    val sentAtMicros: Long,
    @ColumnInfo(name = "content_json")
    val contentJson: String,
    @ColumnInfo(name = "reply_json")
    val replyJson: String? = null,
    @ColumnInfo(name = "edited_at_micros")
    val editedAtMicros: Long? = null,
    @ColumnInfo(name = "reactions_json")
    val reactionsJson: String? = null,
    /** Whether the signed-in user starred the message. */
    @ColumnInfo(name = "is_starred", defaultValue = "0")
    val isStarred: Boolean = false,
    @ColumnInfo(name = "mentions_json")
    val mentionsJson: String? = null,
    @ColumnInfo(name = "link_preview_json")
    val linkPreviewJson: String? = null,
    /** E2EE ciphertext (ADR 0048). Set only for E2EE conversations. */
    @ColumnInfo(name = "ciphertext")
    val ciphertext: String? = null,
    /** Symmetric nonce used to seal the ciphertext. Set only for E2EE conversations. */
    @ColumnInfo(name = "nonce")
    val nonce: String? = null,
    /** Sender device key used to establish the session. Set only for E2EE conversations. */
    @ColumnInfo(name = "sender_key_id")
    val senderKeyId: String? = null,
    /** True when this row carries E2EE ciphertext instead of legacy plaintext body. */
    @ColumnInfo(name = "is_encrypted", defaultValue = "0")
    val isEncrypted: Boolean = false,
)
