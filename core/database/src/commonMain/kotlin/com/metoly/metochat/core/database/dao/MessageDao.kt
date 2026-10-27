@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import com.metoly.metochat.core.database.entity.MessageEntity
import com.metoly.metochat.core.database.entity.TimeKeyRow
import kotlinx.coroutines.flow.Flow

@Dao
public interface MessageDao {

    /** The newest [limit] messages of a conversation, newest first (the server's order). */
    @Query(
        "SELECT * FROM messages WHERE conversation_id = :conversationId " +
            "ORDER BY sent_at_micros DESC, id DESC LIMIT :limit",
    )
    public fun observeNewest(conversationId: String, limit: Int): Flow<List<MessageEntity>>

    /**
     * The newest incoming, plaintext messages for the home-screen widget (ADR 0049 §4), **balanced
     * across conversations**: at most [perChat] from any one chat, [limit] in total, newest first.
     * Without the per-chat cap a single busy group would fill the whole widget and "previous
     * message" could never reach another chat. Own messages and sealed E2EE rows are left out: the
     * widget shows what arrived from other people and can never open ciphertext.
     *
     * The rank is a correlated count of newer messages of the same conversation instead of a
     * window function, so it also works on the older SQLite versions some Android devices ship.
     * `messages` is bounded by the offline cache (R-OFF-8) and indexed by conversation and time.
     */
    @Query(
        "SELECT m.* FROM messages AS m " +
            "WHERE m.sender_id != :viewerId AND m.is_encrypted = 0 " +
            "AND (SELECT COUNT(*) FROM messages AS n WHERE n.conversation_id = m.conversation_id " +
            "AND n.sender_id != :viewerId AND n.is_encrypted = 0 " +
            "AND (n.sent_at_micros > m.sent_at_micros " +
            "OR (n.sent_at_micros = m.sent_at_micros AND n.id > m.id))) < :perChat " +
            "ORDER BY m.sent_at_micros DESC, m.id DESC LIMIT :limit",
    )
    public fun observeRecentIncomingBalanced(
        viewerId: String,
        perChat: Int,
        limit: Int,
    ): Flow<List<MessageEntity>>

    @Query("SELECT id, sent_at_micros AS micros FROM messages WHERE conversation_id = :conversationId")
    public suspend fun sortKeys(conversationId: String): List<TimeKeyRow>

    @Upsert
    public suspend fun upsert(messages: List<MessageEntity>)

    @Query("UPDATE messages SET is_starred = :starred WHERE id = :id")
    public suspend fun setStarred(id: String, starred: Boolean)

    @Query("DELETE FROM messages WHERE id IN (:ids)")
    public suspend fun delete(ids: List<String>)

    @Query("SELECT * FROM messages WHERE id = :id")
    public suspend fun get(id: String): MessageEntity?

    /** How many messages of [conversationId] are stored; a chat with none has no history to break. */
    @Query("SELECT COUNT(*) FROM messages WHERE conversation_id = :conversationId")
    public suspend fun count(conversationId: String): Int

    /** Which of [ids] are stored. */
    @Query("SELECT id FROM messages WHERE id IN (:ids)")
    public suspend fun storedIds(ids: List<String>): List<String>

    /** Deletes the messages of a conversation sent at or before [sentAtMicros] ("delete chat"). */
    @Query("DELETE FROM messages WHERE conversation_id = :conversationId AND sent_at_micros <= :sentAtMicros")
    public suspend fun deleteSentUpTo(conversationId: String, sentAtMicros: Long)

    @Query("DELETE FROM messages WHERE conversation_id = :conversationId")
    public suspend fun deleteConversation(conversationId: String)
}
