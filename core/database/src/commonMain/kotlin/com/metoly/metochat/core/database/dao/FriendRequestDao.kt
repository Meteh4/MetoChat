@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import com.metoly.metochat.core.database.entity.FriendRequestEntity
import com.metoly.metochat.core.database.entity.TimeKeyRow
import kotlinx.coroutines.flow.Flow

@Dao
public interface FriendRequestDao {

    /** The first [limit] incoming requests, newest first (the server's order). */
    @Query("SELECT * FROM friend_requests ORDER BY sent_at_micros DESC, id DESC LIMIT :limit")
    public fun observeFirst(limit: Int): Flow<List<FriendRequestEntity>>

    @Query("SELECT id, sent_at_micros AS micros FROM friend_requests ORDER BY sent_at_micros DESC, id DESC")
    public suspend fun sortKeys(): List<TimeKeyRow>

    /** Keys in and around a refreshed time page, with outside ranges limited to stale cases. */
    @Query(
        "SELECT id, sent_at_micros AS micros FROM friend_requests WHERE (" +
            "(((sent_at_micros < :firstMicros) OR (sent_at_micros = :firstMicros AND id <= :firstId)) " +
            "AND ((sent_at_micros > :lastMicros) OR (sent_at_micros = :lastMicros AND id >= :lastId))) " +
            "OR (:includeBefore AND ((sent_at_micros > :firstMicros) OR " +
            "(sent_at_micros = :firstMicros AND id > :firstId))) " +
            "OR (:includeAfter AND ((sent_at_micros < :lastMicros) OR " +
            "(sent_at_micros = :lastMicros AND id < :lastId)))) " +
            "ORDER BY sent_at_micros DESC, id DESC",
    )
    public suspend fun keysForPageReconcile(
        firstMicros: Long,
        firstId: String,
        lastMicros: Long,
        lastId: String,
        includeBefore: Boolean,
        includeAfter: Boolean,
    ): List<TimeKeyRow>

    /** Deletes the stored tail in SQL, retaining the newest [keepCount] requests. */
    @Query(
        "DELETE FROM friend_requests WHERE id NOT IN (" +
            "SELECT id FROM friend_requests ORDER BY sent_at_micros DESC, id DESC LIMIT :keepCount)",
    )
    public suspend fun trimTo(keepCount: Int): Int

    @Upsert
    public suspend fun upsert(requests: List<FriendRequestEntity>)

    @Query("DELETE FROM friend_requests WHERE id IN (:ids)")
    public suspend fun delete(ids: List<String>)
}
