@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import com.metoly.metochat.core.database.entity.PagingStateEntity
import kotlinx.coroutines.flow.Flow

@Dao
public interface PagingStateDao {

    @Query("SELECT * FROM paging_state WHERE list_key = :listKey")
    public fun observe(listKey: String): Flow<PagingStateEntity?>

    @Query("SELECT * FROM paging_state WHERE list_key = :listKey")
    public suspend fun get(listKey: String): PagingStateEntity?

    @Upsert
    public suspend fun upsert(state: PagingStateEntity)

    @Query("DELETE FROM paging_state WHERE list_key = :listKey")
    public suspend fun delete(listKey: String)
}
