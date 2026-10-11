package com.metoly.metochat.core.model.sticker

import kotlinx.serialization.Serializable

/** A device-local collection of stickers created or imported by the signed-in user. */
@Serializable
public data class StickerPack(
    public val id: String,
    public val name: String,
    public val createdAtMillis: Long,
    public val stickers: List<StickerPackItem> = emptyList(),
)

/** A sticker asset stored in the app's private files directory; messages upload a copy when sent. */
@Serializable
public data class StickerPackItem(
    public val id: String,
    public val packId: String,
    public val name: String,
    public val uri: String,
    public val mimeType: String,
    public val sizeBytes: Long,
    public val position: Int,
)

/** User-correctable failures for local sticker-pack operations. */
@Serializable
public enum class StickerLibraryError {
    InvalidPackName,
    PackNotFound,
    StickerNotFound,
    UnsupportedFile,
    FileTooLarge,
    FileUnreadable,
    BackgroundRemovalUnavailable,
    ProcessingFailed,
    StorageFailure,
}
