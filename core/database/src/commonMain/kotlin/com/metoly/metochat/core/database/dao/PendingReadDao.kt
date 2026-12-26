@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import com.metoly.metochat.core.database.entity.PendingReadEntity
import kotlinx.coroutines.flow.Flow

@Dao
public interface PendingReadDao {

    @Query("SELECT * FROM pending_reads")
    public fun observeAll(): Flow<List<PendingReadEntity>>

    @Upsert
    public suspend fun upsert(read: PendingReadEntity)

    /** Removes the receipt only if it was not replaced by a newer one meanwhile. */
    @Query("DELETE FROM pending_reads WHERE conversation_id = :conversationId AND last_message_id = :lastMessageId")
    public suspend fun delete(conversationId: String, lastMessageId: String)

    @Query("DELETE FROM pending_reads WHERE conversation_id = :conversationId")
    public suspend fun deleteConversation(conversationId: String)
}
