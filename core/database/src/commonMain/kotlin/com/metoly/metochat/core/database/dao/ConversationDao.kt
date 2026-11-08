@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import com.metoly.metochat.core.database.entity.ConversationEntity
import com.metoly.metochat.core.database.entity.ConversationKeyRow
import com.metoly.metochat.core.database.entity.TimeKeyRow
import com.metoly.metochat.core.database.entity.UnreadCountRow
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
     * first, then the most recent activity (ADR 0032). Archived chats are their own list
     * ([observeFirstArchived]) and never appear here (ADR 0033).
     */
    @Query(
        "SELECT * FROM conversations WHERE kind = :kind AND archived_at_micros IS NULL " +
            "ORDER BY (pinned_at_micros IS NOT NULL) DESC, last_activity_micros DESC, id DESC LIMIT :limit",
    )
    public fun observeFirstPinned(kind: String, limit: Int): Flow<List<ConversationEntity>>

    /**
     * The first [limit] archived rows of [kind], in the same order as the chat list: pinned first,
     * then the most recent activity (ADR 0032, ADR 0033).
     */
    @Query(
        "SELECT * FROM conversations WHERE kind = :kind AND archived_at_micros IS NOT NULL " +
            "ORDER BY (pinned_at_micros IS NOT NULL) DESC, last_activity_micros DESC, id DESC LIMIT :limit",
    )
    public fun observeFirstArchived(kind: String, limit: Int): Flow<List<ConversationEntity>>

    /**
     * Every stored conversation in the chat list's order (ADR 0032/0033), including the archived
     * ones. The home-screen widget publisher reads this once per change to build both its chat rows
     * (non-archived, first page) and the index it resolves message senders against (ADR 0049 §2).
     * The table is bounded (R-OFF-8), so a full observation is cheap and needs no cursor.
     */
    @Query(
        "SELECT * FROM conversations " +
            "ORDER BY (pinned_at_micros IS NOT NULL) DESC, last_activity_micros DESC, id DESC",
    )
    public fun observeWidgetConversations(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE id = :id")
    public fun observe(id: String): Flow<ConversationEntity?>

    /** The stored row of [id]; `null` when the conversation has not been synced yet. */
    @Query("SELECT * FROM conversations WHERE id = :id")
    public suspend fun get(id: String): ConversationEntity?

    @Query("SELECT id, last_activity_micros AS micros FROM conversations WHERE kind = :kind ORDER BY last_activity_micros DESC, id DESC")
    public suspend fun sortKeys(kind: String): List<TimeKeyRow>

    /** Keys in and around a refreshed ordinary kind page (the group list). */
    @Query(
        "SELECT id, last_activity_micros AS micros FROM conversations WHERE kind = :kind AND (" +
            "(((last_activity_micros < :firstMicros) OR " +
            "(last_activity_micros = :firstMicros AND id <= :firstId)) AND " +
            "((last_activity_micros > :lastMicros) OR " +
            "(last_activity_micros = :lastMicros AND id >= :lastId))) " +
            "OR (:includeBefore AND ((last_activity_micros > :firstMicros) OR " +
            "(last_activity_micros = :firstMicros AND id > :firstId))) " +
            "OR (:includeAfter AND ((last_activity_micros < :lastMicros) OR " +
            "(last_activity_micros = :lastMicros AND id < :lastId)))) " +
            "ORDER BY last_activity_micros DESC, id DESC",
    )
    public suspend fun keysForKindPageReconcile(
        kind: String,
        firstMicros: Long,
        firstId: String,
        lastMicros: Long,
        lastId: String,
        includeBefore: Boolean,
        includeAfter: Boolean,
    ): List<TimeKeyRow>

    /** Every stored chat-list conversation of [kind], reduced to its key (ADR 0032, ADR 0033). */
    @Query(
        "SELECT id, pinned_at_micros, last_activity_micros AS micros FROM conversations " +
            "WHERE kind = :kind AND archived_at_micros IS NULL " +
            "ORDER BY (pinned_at_micros IS NOT NULL) DESC, last_activity_micros DESC, id DESC",
    )
    public suspend fun pinnedKeys(kind: String): List<ConversationKeyRow>

    /** Every stored archived conversation of [kind], reduced to its key (ADR 0033). */
    @Query(
        "SELECT id, pinned_at_micros, last_activity_micros AS micros FROM conversations " +
            "WHERE kind = :kind AND archived_at_micros IS NOT NULL " +
            "ORDER BY (pinned_at_micros IS NOT NULL) DESC, last_activity_micros DESC, id DESC",
    )
    public suspend fun archivedKeys(kind: String): List<ConversationKeyRow>

    /** Keys in and around a refreshed pinned-first direct chat page. */
    @Query(
        "SELECT id, pinned_at_micros, last_activity_micros AS micros FROM conversations " +
            "WHERE kind = :kind AND archived_at_micros IS NULL AND (" +
            "(((pinned_at_micros IS NOT NULL) < :firstPinned OR " +
            "((pinned_at_micros IS NOT NULL) = :firstPinned AND " +
            "(last_activity_micros < :firstMicros OR " +
            "(last_activity_micros = :firstMicros AND id <= :firstId)))) AND " +
            "((pinned_at_micros IS NOT NULL) > :lastPinned OR " +
            "((pinned_at_micros IS NOT NULL) = :lastPinned AND " +
            "(last_activity_micros > :lastMicros OR " +
            "(last_activity_micros = :lastMicros AND id >= :lastId))))) " +
            "OR (:includeBefore AND ((pinned_at_micros IS NOT NULL) > :firstPinned OR " +
            "((pinned_at_micros IS NOT NULL) = :firstPinned AND " +
            "(last_activity_micros > :firstMicros OR " +
            "(last_activity_micros = :firstMicros AND id > :firstId))))) " +
            "OR (:includeAfter AND ((pinned_at_micros IS NOT NULL) < :lastPinned OR " +
            "((pinned_at_micros IS NOT NULL) = :lastPinned AND " +
            "(last_activity_micros < :lastMicros OR " +
            "(last_activity_micros = :lastMicros AND id < :lastId)))))) " +
            "ORDER BY (pinned_at_micros IS NOT NULL) DESC, last_activity_micros DESC, id DESC",
    )
    public suspend fun pinnedKeysForPageReconcile(
        kind: String,
        firstPinned: Boolean,
        firstMicros: Long,
        firstId: String,
        lastPinned: Boolean,
        lastMicros: Long,
        lastId: String,
        includeBefore: Boolean,
        includeAfter: Boolean,
    ): List<ConversationKeyRow>

    /** Keys in and around a refreshed pinned-first archive page. */
    @Query(
        "SELECT id, pinned_at_micros, last_activity_micros AS micros FROM conversations " +
            "WHERE kind = :kind AND archived_at_micros IS NOT NULL AND (" +
            "(((pinned_at_micros IS NOT NULL) < :firstPinned OR " +
            "((pinned_at_micros IS NOT NULL) = :firstPinned AND " +
            "(last_activity_micros < :firstMicros OR " +
            "(last_activity_micros = :firstMicros AND id <= :firstId)))) AND " +
            "((pinned_at_micros IS NOT NULL) > :lastPinned OR " +
            "((pinned_at_micros IS NOT NULL) = :lastPinned AND " +
            "(last_activity_micros > :lastMicros OR " +
            "(last_activity_micros = :lastMicros AND id >= :lastId))))) " +
            "OR (:includeBefore AND ((pinned_at_micros IS NOT NULL) > :firstPinned OR " +
            "((pinned_at_micros IS NOT NULL) = :firstPinned AND " +
            "(last_activity_micros > :firstMicros OR " +
            "(last_activity_micros = :firstMicros AND id > :firstId))))) " +
            "OR (:includeAfter AND ((pinned_at_micros IS NOT NULL) < :lastPinned OR " +
            "((pinned_at_micros IS NOT NULL) = :lastPinned AND " +
            "(last_activity_micros < :lastMicros OR " +
            "(last_activity_micros = :lastMicros AND id < :lastId)))))) " +
            "ORDER BY (pinned_at_micros IS NOT NULL) DESC, last_activity_micros DESC, id DESC",
    )
    public suspend fun archivedKeysForPageReconcile(
        kind: String,
        firstPinned: Boolean,
        firstMicros: Long,
        firstId: String,
        lastPinned: Boolean,
        lastMicros: Long,
        lastId: String,
        includeBefore: Boolean,
        includeAfter: Boolean,
    ): List<ConversationKeyRow>

    /** Trims a kind's ordinary list to its most recent rows (used for the group list). */
    @Query(
        "DELETE FROM conversations WHERE kind = :kind AND id NOT IN (" +
            "SELECT id FROM conversations WHERE kind = :kind " +
            "ORDER BY last_activity_micros DESC, id DESC LIMIT :keepCount)",
    )
    public suspend fun trimKindTo(kind: String, keepCount: Int): Int

    /** Trims the direct chat list in pinned-first order, without loading its keys into memory. */
    @Query(
        "DELETE FROM conversations WHERE kind = :kind AND archived_at_micros IS NULL AND id NOT IN (" +
            "SELECT id FROM conversations WHERE kind = :kind AND archived_at_micros IS NULL " +
            "ORDER BY (pinned_at_micros IS NOT NULL) DESC, last_activity_micros DESC, id DESC LIMIT :keepCount)",
    )
    public suspend fun trimPinnedTo(kind: String, keepCount: Int): Int

    /** Trims the archive in pinned-first order, without loading its keys into memory. */
    @Query(
        "DELETE FROM conversations WHERE kind = :kind AND archived_at_micros IS NOT NULL AND id NOT IN (" +
            "SELECT id FROM conversations WHERE kind = :kind AND archived_at_micros IS NOT NULL " +
            "ORDER BY (pinned_at_micros IS NOT NULL) DESC, last_activity_micros DESC, id DESC LIMIT :keepCount)",
    )
    public suspend fun trimArchivedTo(kind: String, keepCount: Int): Int

    /**
     * The unread count of every archived conversation, for the count its filter pill wears
     * (ADR 0033). One row per archived chat, summed in Kotlin: Room's code generation cannot type
     * a `COALESCE(SUM(...), 0)` column and refuses to compile the generated DAO, while a plain
     * column projection is a type it knows.
     */
    @Query("SELECT unread_count FROM conversations WHERE kind = :kind AND archived_at_micros IS NOT NULL")
    public fun observeArchivedUnreadCounts(kind: String): Flow<List<UnreadCountRow>>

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

    /** The stored archive instant of one conversation, `null` when it is not archived. */
    @Query("SELECT archived_at_micros FROM conversations WHERE id = :id")
    public suspend fun archivedAt(id: String): Long?

    /**
     * Optimistic archive: the row leaves the chat list — or comes back to it — before the server
     * confirms it (ADR 0033).
     */
    @Query("UPDATE conversations SET archived_at_micros = :archivedAtMicros WHERE id = :id")
    public suspend fun setArchivedAt(id: String, archivedAtMicros: Long?)
}
