@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import com.metoly.metochat.core.database.entity.MlsStorageRecordEntity

/** Raw protected-envelope rows for the OpenMLS storage adapter. Never accepts or returns plaintext. */
@Dao
public interface MlsStorageRecordDao {

    @Query(
        "SELECT * FROM mls_storage_records " +
            "WHERE owner_id = :ownerId AND label = :label AND record_key = :recordKey " +
            "ORDER BY item_index",
    )
    public suspend fun read(ownerId: String, label: String, recordKey: String): List<MlsStorageRecordEntity>

    @Query(
        "SELECT * FROM mls_storage_records " +
            "WHERE owner_id = :ownerId AND label = :label " +
            "ORDER BY record_key, item_index",
    )
    public suspend fun readList(ownerId: String, label: String): List<MlsStorageRecordEntity>

    @Query(
        "SELECT COALESCE(MAX(item_index), -1) + 1 FROM mls_storage_records " +
            "WHERE owner_id = :ownerId AND label = :label AND record_key = :recordKey",
    )
    public suspend fun nextItemIndex(ownerId: String, label: String, recordKey: String): Long

    /** Index zero is the singleton value; callers use [nextItemIndex] for append rows in one transaction. */
    @Upsert
    public suspend fun write(record: MlsStorageRecordEntity)

    @Query(
        "DELETE FROM mls_storage_records " +
            "WHERE owner_id = :ownerId AND label = :label AND record_key = :recordKey",
    )
    public suspend fun delete(ownerId: String, label: String, recordKey: String)

    @Query("DELETE FROM mls_storage_records WHERE owner_id = :ownerId AND label = :label")
    public suspend fun deleteList(ownerId: String, label: String)
}
