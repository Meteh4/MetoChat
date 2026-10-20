@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import com.metoly.metochat.core.database.entity.ConversationEntity
import com.metoly.metochat.core.database.entity.ConversationKeyRow
import com.metoly.metochat.core.database.entity.TimeKeyRow
import kotlinx.coroutines.flow.Flow

@Dao
public interface ConversationDao {

    /**
     * The first [limit] rows of [kind], most recent activity first. The group list's order; the
     * Chats tab leads with the pinned chats instead ([observeFirstPinned]).
     */
    @Query("SELECT * FROM conversations WHERE kind = :kind ORDER BY last_activity_micros DESC, id DESC LIMIT :limit")
    public fun observeFirst(kind: String, limit: Int): Flow<List<ConversationEntity>>

    /**
     * The first [limit] rows of [kind] in the chat list's own order: the pinned conversations
     * first, then the most recent activity (ADR 0032).
     */
    @Query(
        "SELECT * FROM conversations WHERE kind = :kind " +
            "ORDER BY (pinned_at_micros IS NOT NULL) DESC, last_activity_micros DESC, id DESC LIMIT :limit",
    )
    public fun observeFirstPinned(kind: String, limit: Int): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE id = :id")
    public fun observe(id: String): Flow<ConversationEntity?>

    @Query("SELECT id, last_activity_micros AS micros FROM conversations WHERE kind = :kind")
    public suspend fun sortKeys(kind: String): List<TimeKeyRow>

    /** Every stored conversation of [kind], reduced to its key in the chat list's order (ADR 0032). */
    @Query("SELECT id, pinned_at_micros, last_activity_micros AS micros FROM conversations WHERE kind = :kind")
    public suspend fun pinnedKeys(kind: String): List<ConversationKeyRow>

    @Upsert
    public suspend fun upsert(conversations: List<ConversationEntity>)

    @Query("DELETE FROM conversations WHERE id IN (:ids)")
    public suspend fun delete(ids: List<String>)

    /** Optimistic read receipt: the user has seen everything. */
    @Query("UPDATE conversations SET unread_count = 0 WHERE id = :id")
    public suspend fun clearUnread(id: String)

    /** The stored mute state of one conversation, `null` when it is not silenced. */
    @Query("SELECT muted_until_micros FROM conversations WHERE id = :id")
    public suspend fun mutedUntil(id: String): Long?

    /** Optimistic mute: the chat list shows the change before the server confirms it. */
    @Query("UPDATE conversations SET muted_until_micros = :mutedUntilMicros WHERE id = :id")
    public suspend fun setMutedUntil(id: String, mutedUntilMicros: Long?)

    /** The stored pin instant of one conversation, `null` when it is not pinned. */
    @Query("SELECT pinned_at_micros FROM conversations WHERE id = :id")
    public suspend fun pinnedAt(id: String): Long?

    /** Optimistic pin: the chat list shows the change before the server confirms it (ADR 0032). */
    @Query("UPDATE conversations SET pinned_at_micros = :pinnedAtMicros WHERE id = :id")
    public suspend fun setPinnedAt(id: String, pinnedAtMicros: Long?)
}
