package com.metoly.metochat.core.database.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.PrimaryKey

/** A user-created sticker pack stored only on this device. */
@Entity(tableName = "sticker_packs")
public data class StickerPackEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "created_at_millis")
    val createdAtMillis: Long,
)
