@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import kotlinx.serialization.Serializable

/**
 * An own message the server has not confirmed yet. Persisted so that messages written offline,
 * or while the app was killed, are still delivered later.
 *
 * @property contentJson the `OutgoingMessage` as JSON: the content the sender sees, how far the
 *   delivery got, and the error.
 * @property failureJson `null` while pending; otherwise the failure as `MessageError` JSON.
 * @property deliveryJson how far the delivery got (draft, prepared files, uploads) as JSON.
 */
 */
@Serializable
@Entity(
    tableName = "outbox",
    indices = [Index(value = ["conversation_id", "created_at_micros"])],
)
public data class OutboxEntity(
    @PrimaryKey
    @ColumnInfo(name = "client_id")
    val clientId: String,
    @ColumnInfo(name = "conversation_id")
    val conversationId: String,
    @ColumnInfo(name = "created_at_micros")
    val createdAtMicros: Long,
    @ColumnInfo(name = "content_json")
    val contentJson: String,
    @ColumnInfo(name = "failure_json")
    val failureJson: String?,
    @ColumnInfo(name = "delivery_json")
    val deliveryJson: String,
)
