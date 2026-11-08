@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import com.metoly.metochat.core.database.entity.FriendEntity
import com.metoly.metochat.core.database.entity.NameKeyRow
import kotlinx.coroutines.flow.Flow

@Dao
public interface FriendDao {

    /** The first [limit] friends by name (the server's order: `sort_key`, then id, byte-wise). */
    @Query("SELECT * FROM friends ORDER BY sort_key ASC, user_id ASC LIMIT :limit")
    public fun observeFirst(limit: Int): Flow<List<FriendEntity>>

    @Query("SELECT user_id AS id, sort_key FROM friends ORDER BY sort_key ASC, user_id ASC")
    public suspend fun sortKeys(): List<NameKeyRow>

    /** Keys in and around a refreshed name page, with before/after scans enabled only when needed. */
    @Query(
        "SELECT user_id AS id, sort_key FROM friends WHERE (" +
            "(((sort_key > :firstSortKey) OR (sort_key = :firstSortKey AND user_id >= :firstId)) " +
            "AND ((sort_key < :lastSortKey) OR (sort_key = :lastSortKey AND user_id <= :lastId))) " +
            "OR (:includeBefore AND ((sort_key < :firstSortKey) OR " +
            "(sort_key = :firstSortKey AND user_id < :firstId))) " +
            "OR (:includeAfter AND ((sort_key > :lastSortKey) OR " +
            "(sort_key = :lastSortKey AND user_id > :lastId)))) " +
            "ORDER BY sort_key ASC, user_id ASC",
    )
    public suspend fun keysForPageReconcile(
        firstSortKey: String,
        firstId: String,
        lastSortKey: String,
        lastId: String,
        includeBefore: Boolean,
        includeAfter: Boolean,
    ): List<NameKeyRow>

    /** Deletes the stored tail in SQL, retaining the first [keepCount] friends by name. */
    @Query(
        "DELETE FROM friends WHERE user_id NOT IN (" +
            "SELECT user_id FROM friends ORDER BY sort_key ASC, user_id ASC LIMIT :keepCount)",
    )
    public suspend fun trimTo(keepCount: Int): Int

    @Upsert
    public suspend fun upsert(friends: List<FriendEntity>)

    @Query("DELETE FROM friends WHERE user_id IN (:ids)")
    public suspend fun delete(ids: List<String>)
}
