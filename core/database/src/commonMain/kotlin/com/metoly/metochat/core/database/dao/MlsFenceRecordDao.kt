@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import com.metoly.metochat.core.database.entity.MlsStorageRecordEntity

/** Conditional operations over a reserved protected-record namespace. No plaintext enters this DAO. */
@Dao
public interface MlsFenceRecordDao {
    @Query(
        "SELECT * FROM mls_storage_records WHERE owner_id = :ownerId AND label = :label " +
            "AND record_key = :recordKey ORDER BY item_index",
    )
    public suspend fun rows(ownerId: String, label: String, recordKey: String): List<MlsStorageRecordEntity>

    /** Caller must hold the Room writer transaction and check that the logical key has no rows. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    public suspend fun insertIfAbsent(record: MlsStorageRecordEntity): Long

    /** The old authenticated envelope is the compare token; an extra list item refuses the swap. */
    @Query(
        "UPDATE mls_storage_records SET ciphertext = :replacement " +
            "WHERE owner_id = :ownerId AND label = :label AND record_key = :recordKey " +
            "AND item_index = 0 AND schema_generation = :schemaGeneration AND ciphertext = :expected " +
            "AND NOT EXISTS (SELECT 1 FROM mls_storage_records AS other WHERE " +
            "other.owner_id = :ownerId AND other.label = :label AND other.record_key = :recordKey " +
            "AND other.item_index <> 0)",
    )
    public suspend fun replaceIfUnchanged(
        ownerId: String,
        label: String,
        recordKey: String,
        schemaGeneration: Int,
        expected: ByteArray,
        replacement: ByteArray,
    ): Int
}
