@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import com.metoly.metochat.core.database.entity.MlsStorageRecordEntity

/** Raw protected-envelope rows for the OpenMLS storage adapter. Never accepts or returns plaintext. */
@Dao
public interface MlsStorageRecordDao {

    /** Reads the singleton value at index zero. List values are read with [readList]. */
    @Query(
        "SELECT * FROM mls_storage_records " +
            "WHERE owner_id = :ownerId AND label = :label AND record_key = :recordKey AND item_index = 0",
    )
    public suspend fun read(ownerId: String, label: String, recordKey: String): MlsStorageRecordEntity?

    /** Reads an append-only list in insertion order. An absent list is an empty list. */
    @Query(
        "SELECT * FROM mls_storage_records " +
            "WHERE owner_id = :ownerId AND label = :label AND record_key = :recordKey " +
            "ORDER BY item_index",
    )
    public suspend fun readList(ownerId: String, label: String, recordKey: String): List<MlsStorageRecordEntity>

    /** The next list position; callers invoke this and [write] inside one Room write transaction. */
    @Query(
        "SELECT COALESCE(MAX(item_index), -1) + 1 FROM mls_storage_records " +
            "WHERE owner_id = :ownerId AND label = :label AND record_key = :recordKey",
    )
    public suspend fun nextItemIndex(ownerId: String, label: String, recordKey: String): Long

    /** Writes one protected envelope at [MlsStorageRecordEntity.itemIndex]. */
    @Upsert
    public suspend fun write(record: MlsStorageRecordEntity)

    /** Deletes the singleton or complete list for one logical key. */
    @Query(
        "DELETE FROM mls_storage_records " +
            "WHERE owner_id = :ownerId AND label = :label AND record_key = :recordKey",
    )
    public suspend fun delete(ownerId: String, label: String, recordKey: String)

    /** Removes exactly one list position; the primitive layer authenticates the item first. */
    @Query(
        "DELETE FROM mls_storage_records " +
            "WHERE owner_id = :ownerId AND label = :label AND record_key = :recordKey AND item_index = :itemIndex",
    )
    public suspend fun deleteListItem(ownerId: String, label: String, recordKey: String, itemIndex: Long)
}
