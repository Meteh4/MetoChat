@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey
import kotlinx.serialization.Serializable

/** Metadata for one sticker file in the app-private sticker-library directory. */
@Serializable
@Entity(
    tableName = "sticker_pack_items",
    foreignKeys = [
        ForeignKey(
            entity = StickerPackEntity::class,
            parentColumns = ["id"],
            childColumns = ["pack_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["pack_id"])],
)
public data class StickerPackItemEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "pack_id")
    val packId: String,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "uri")
    val uri: String,
    @ColumnInfo(name = "mime_type")
    val mimeType: String,
    @ColumnInfo(name = "size_bytes")
    val sizeBytes: Long,
    @ColumnInfo(name = "position")
    val position: Int,
    @ColumnInfo(name = "updated_at_millis", defaultValue = "0")
    val updatedAtMillis: Long = 0,
    @ColumnInfo(name = "is_deleted", defaultValue = "0")
    val isDeleted: Boolean = false,
    /**
     * The account's private backup has not accepted this row yet (ADR 0041). Set by every local
     * change, cleared only after the cloud write succeeded, so it survives restarts and is
     * independent of device clocks.
     */
    @ColumnInfo(name = "backup_pending", defaultValue = "1")
    val backupPending: Boolean = true,
)
