@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index

/**
 * One encrypted OpenMLS provider value. `ciphertext` must contain the P01 protected-record envelope,
 * never raw OpenMLS serialization. This table is only the durable byte-row layer; callers must
 * authenticate/decrypt with owner, label, key, and schema-generation context before handing a value
 * to OpenMLS.
 */
@Entity(
    tableName = "mls_storage_records",
    primaryKeys = ["owner_id", "label", "record_key", "item_index"],
    indices = [Index(value = ["owner_id", "label", "record_key"])],
)
public data class MlsStorageRecordEntity(
    @ColumnInfo(name = "owner_id")
    val ownerId: String,
    @ColumnInfo(name = "label")
    val label: String,
    /** Lower-case hexadecimal encoding of the opaque OpenMLS provider key; never used as ciphertext. */
    @ColumnInfo(name = "record_key")
    val recordKey: String,
    /** Zero for a singleton write; append rows use increasing indices within the same logical key. */
    @ColumnInfo(name = "item_index")
    val itemIndex: Long,
    /** Protected-record schema generation, separately authenticated inside the envelope. */
    @ColumnInfo(name = "schema_generation")
    val schemaGeneration: Int,
    /** P01 protected-record envelope only. */
    @ColumnInfo(name = "ciphertext")
    val ciphertext: ByteArray,
)
