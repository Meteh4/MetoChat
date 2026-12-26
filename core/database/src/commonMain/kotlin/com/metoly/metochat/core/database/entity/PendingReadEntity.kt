@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.PrimaryKey
import kotlinx.serialization.Serializable

/** A read receipt (`mark_conversation_read`) waiting for the network; one per conversation. */
@Serializable
@Entity(tableName = "pending_reads")
public data class PendingReadEntity(
    @PrimaryKey
    @ColumnInfo(name = "conversation_id")
    val conversationId: String,
    @ColumnInfo(name = "last_message_id")
    val lastMessageId: String,
)
