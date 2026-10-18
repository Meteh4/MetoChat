@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.dao

import androidx.room3.Dao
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

    @Query("DELETE FROM outbox WHERE client_id = :clientId")
    public suspend fun delete(clientId: String)

    /** Discards unsent messages after the signed-in user leaves a group. */
    @Query("DELETE FROM outbox WHERE conversation_id = :conversationId")
    public suspend fun deleteConversation(conversationId: String)
}
