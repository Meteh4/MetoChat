@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.PrimaryKey
import kotlinx.serialization.Serializable

/**
 * One sticker the user sent lately, for the picker's "Recent" row. Device-local: it is not backed
 * up and is erased with the rest of the account's data. [key] is `library:<sticker_id>` or
 * `bundled:<id>`, so sending the same sticker again only moves it to the front.
 */
@Serializable
@Entity(tableName = "sticker_recent_uses")
public data class StickerRecentUseEntity(
    @PrimaryKey
    @ColumnInfo(name = "key")
    val key: String,
    @ColumnInfo(name = "pack_id")
    val packId: String?,
    @ColumnInfo(name = "sticker_id")
    val stickerId: String?,
    @ColumnInfo(name = "bundled_id")
    val bundledId: String?,
    @ColumnInfo(name = "used_at_millis")
    val usedAtMillis: Long,
)
