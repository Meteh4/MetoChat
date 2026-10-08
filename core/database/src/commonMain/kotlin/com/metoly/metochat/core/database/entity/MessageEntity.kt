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
)
