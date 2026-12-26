@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.sticker

import kotlinx.serialization.Serializable

/** An offline-first sticker pack whose metadata is backed up privately for the signed-in user. */
@Serializable
public data class StickerPack(
    public val id: String,
    public val name: String,
    public val createdAtMillis: Long,
    public val stickers: List<StickerPackItem> = emptyList(),
)

/** A locally cached sticker asset; a private cloud backup is synced separately and messages upload a copy when sent. */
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
    /** An animation with more frames or pixels than a sticker may carry even after thinning. */
    AnimationTooLong,
}

/** Which sticker a recent use points at: one of the user's own, or one shipped with the app. */
@Serializable
public sealed interface StickerRef {

    @Serializable
    public data class Library(val packId: String, val stickerId: String) : StickerRef

    @Serializable
    public data class Bundled(val id: String) : StickerRef
}

/** A sticker the user sent lately; the library lists the newest ones first. */
@Serializable
public data class RecentSticker(
    public val ref: StickerRef,
    public val usedAtMillis: Long,
)
