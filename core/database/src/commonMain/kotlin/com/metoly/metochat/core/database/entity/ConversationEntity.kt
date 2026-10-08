package com.metoly.metochat.core.database.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import kotlinx.serialization.Serializable

/**
 * A cached direct conversation of the signed-in user (one row of `get_my_conversations`).
 *
 * Instants are stored as microseconds since the epoch: the precision of Postgres `timestamptz`, so
 * a stored value can be sent back as an exact keyset cursor.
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
    val peerId: String,
    @ColumnInfo(name = "peer_username")
    val peerUsername: String,
    @ColumnInfo(name = "peer_display_name")
    val peerDisplayName: String?,
    @ColumnInfo(name = "peer_avatar_url")
    val peerAvatarUrl: String?,
    @ColumnInfo(name = "peer_last_read_micros")
    val peerLastReadMicros: Long?,
    @ColumnInfo(name = "unread_count")
    val unreadCount: Int,
    @ColumnInfo(name = "last_message_id")
    val lastMessageId: String?,
    @ColumnInfo(name = "last_message_sender_id")
    val lastMessageSenderId: String?,
    /** `public.message_kind` value. */
    @ColumnInfo(name = "last_message_kind")
    val lastMessageKind: String?,
    @ColumnInfo(name = "last_message_text")
    val lastMessageText: String?,
    @ColumnInfo(name = "last_message_sent_micros")
    val lastMessageSentMicros: Long?,
    @ColumnInfo(name = "last_message_attachment_count")
    val lastMessageAttachmentCount: Int,
    @ColumnInfo(name = "last_message_file_name")
    val lastMessageFileName: String?,
    @ColumnInfo(name = "last_message_duration_ms")
    val lastMessageDurationMillis: Long?,
)
