@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.PrimaryKey
import kotlinx.serialization.Serializable

/**
 * What is written but not sent in one conversation, kept so that leaving the chat (or the app)
 * does not throw it away (ADR 0034).
 *
 * A draft is not an [OutboxEntity]: nothing of it is on its way to the server, so it never takes
 * part in delivery, retries or the send order. It is user-authored text, so it ships a migration
 * (R-OFF-7) and is erased with the rest of the account's data on sign-out (R-OFF-6).
 *
 * @property text the message field, exactly as the user left it (never trimmed on write).
 * @property replyJson the `ReplyPreview` the next message would quote, as JSON; `null` when the
 *   composer is not replying.
 * @property updatedAtMicros when the draft was last written (R-OFF-9: epoch microseconds).
 */
@Serializable
@Entity(tableName = "composer_drafts")
public data class ComposerDraftEntity(
    @PrimaryKey
    @ColumnInfo(name = "conversation_id")
    val conversationId: String,
    @ColumnInfo(name = "text")
    val text: String,
    @ColumnInfo(name = "reply_json")
    val replyJson: String?,
    @ColumnInfo(name = "updated_at_micros")
    val updatedAtMicros: Long,
)
