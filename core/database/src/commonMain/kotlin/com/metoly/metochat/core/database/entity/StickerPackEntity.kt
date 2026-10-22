@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.PrimaryKey
import kotlinx.serialization.Serializable

/** A user's sticker pack, kept locally for offline use and cloud-backup conflict resolution. */
@Serializable
@Entity(tableName = "sticker_packs")
public data class StickerPackEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "created_at_millis")
    val createdAtMillis: Long,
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
