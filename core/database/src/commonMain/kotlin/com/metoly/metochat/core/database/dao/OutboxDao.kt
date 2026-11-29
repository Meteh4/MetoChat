@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Upsert
import com.metoly.metochat.core.database.entity.OutboxEntity
import kotlinx.coroutines.flow.Flow

@Dao
public interface OutboxDao {

    /** Unconfirmed messages of a conversation, newest first. */
    @Query("SELECT * FROM outbox WHERE conversation_id = :conversationId ORDER BY created_at_micros DESC, client_id DESC")
    public fun observeByConversation(conversationId: String): Flow<List<OutboxEntity>>

    /** Every unconfirmed message, oldest first (the order to deliver them in). */
    @Query("SELECT * FROM outbox ORDER BY created_at_micros ASC, client_id ASC")
    public suspend fun all(): List<OutboxEntity>

    @Query("SELECT * FROM outbox WHERE client_id = :clientId")
    public suspend fun get(clientId: String): OutboxEntity?

    @Upsert
    public suspend fun upsert(message: OutboxEntity)

    /** Insert only while this client id is still absent; -1 means an existing row won. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    public suspend fun insertIfAbsent(message: OutboxEntity): Long

    /** Replace only the exact row that the caller inspected; the returned count must be one. */
    @Query(
        "UPDATE outbox SET conversation_id = :conversationId, created_at_micros = :createdAtMicros, " +
            "content_json = :contentJson, failure_json = :failureJson, delivery_json = :deliveryJson " +
            "WHERE client_id = :clientId AND conversation_id = :expectedConversationId " +
            "AND created_at_micros = :expectedCreatedAtMicros AND content_json = :expectedContentJson " +
            "AND failure_json IS :expectedFailureJson AND delivery_json = :expectedDeliveryJson",
    )
    public suspend fun replaceIfUnchanged(
        clientId: String,
        conversationId: String,
        createdAtMicros: Long,
        contentJson: String,
        failureJson: String?,
        deliveryJson: String,
        expectedConversationId: String,
        expectedCreatedAtMicros: Long,
        expectedContentJson: String,
        expectedFailureJson: String?,
        expectedDeliveryJson: String,
    ): Int

    /** Delete only the exact row inspected by the caller; returns the affected-row count. */
    @Query(
        "DELETE FROM outbox WHERE client_id = :clientId AND conversation_id = :conversationId " +
            "AND created_at_micros = :createdAtMicros AND content_json = :contentJson " +
            "AND failure_json IS :failureJson AND delivery_json = :deliveryJson",
    )
    public suspend fun deleteIfUnchanged(
        clientId: String,
        conversationId: String,
        createdAtMicros: Long,
        contentJson: String,
        failureJson: String?,
        deliveryJson: String,
    ): Int

    @Query("DELETE FROM outbox WHERE client_id = :clientId")
    public suspend fun delete(clientId: String)

    /** Discards unsent messages after the signed-in user leaves a group. */
    @Query("DELETE FROM outbox WHERE conversation_id = :conversationId")
    public suspend fun deleteConversation(conversationId: String)
}
