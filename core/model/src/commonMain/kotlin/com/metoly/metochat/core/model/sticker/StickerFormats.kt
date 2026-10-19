@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.sticker

/**
 * What a sticker file may be, shared by the local library, its private backup, and the message
 * pipeline, and mirrored by the database (`send_message`, `sticker_pack_items`, the
 * `sticker-library` bucket): still PNG and WebP, animated WebP, and GIF — the latter kept animated
 * end to end, so a GIF picked from the device plays as a sticker. One list here, so a format is
 * never accepted in one place and refused in the next.
 */
public object StickerFormats {
    public const val PNG: String = "image/png"
    public const val WEBP: String = "image/webp"
    public const val GIF: String = "image/gif"

    /** Every type a sticker may be stored and sent as. */
    public val MIME_TYPES: Set<String> = setOf(PNG, WEBP, GIF)

    /** The largest sticker file, the same cap as the backup bucket's (`file_size_limit`). */
    public const val MAX_BYTES: Int = 5 * 1024 * 1024

    /** The most frames an animated sticker keeps; longer animations are thinned on import. */
    public const val MAX_ANIMATION_FRAMES: Int = 90

    /** The longest side of a stored sticker; larger images are scaled down on import. */
    public const val MAX_DIMENSION: Int = 512

    /**
     * The decoded-pixel budget of an animated sticker (`width × height × frames`), which bounds
     * what every chat row and picker cell may hold in memory while it plays.
     */
    public const val MAX_ANIMATION_PIXELS: Long = 8_000_000L

    /** [mimeType] without parameters, lower case; `null` for a blank value. */
    public fun normalize(mimeType: String?): String? =
        mimeType?.substringBefore(';')?.trim()?.lowercase()?.takeIf(String::isNotEmpty)

    /** Whether a sticker may be stored as [mimeType] (after [normalize]). */
    public fun isSupported(mimeType: String?): Boolean = normalize(mimeType) in MIME_TYPES

    /** The file extension of a supported type (`png`, `webp`, `gif`); `null` for any other. */
    public fun extensionFor(mimeType: String?): String? = when (normalize(mimeType)) {
        PNG -> "png"
        WEBP -> "webp"
        GIF -> "gif"
        else -> null
    }

    /** Whether [mimeType] is a format that can carry animation (frames are checked by decoding). */
    public fun canAnimate(mimeType: String?): Boolean = when (normalize(mimeType)) {
        GIF, WEBP, PNG -> true
        else -> false
    }
}
