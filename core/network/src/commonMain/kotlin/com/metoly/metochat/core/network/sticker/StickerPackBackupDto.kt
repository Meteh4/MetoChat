@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.sticker

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Account-owned pack metadata stored beside the private sticker objects in Supabase. */
@Serializable
public data class StickerPackBackupDto(
    public val id: String,
    @SerialName("user_id") public val userId: String,
    public val name: String,
    @SerialName("created_at_millis") public val createdAtMillis: Long,
    @SerialName("updated_at_millis") public val updatedAtMillis: Long,
    @SerialName("is_deleted") public val isDeleted: Boolean,
)

/** Metadata and private Storage path for one backed-up sticker. */
@Serializable
public data class StickerPackItemBackupDto(
    public val id: String,
    @SerialName("user_id") public val userId: String,
    @SerialName("pack_id") public val packId: String,
    public val name: String,
    @SerialName("storage_path") public val storagePath: String,
    @SerialName("mime_type") public val mimeType: String,
    @SerialName("size_bytes") public val sizeBytes: Long,
    public val position: Int,
    @SerialName("updated_at_millis") public val updatedAtMillis: Long,
    @SerialName("is_deleted") public val isDeleted: Boolean,
)
