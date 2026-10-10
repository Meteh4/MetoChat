package com.metoly.metochat.core.model.message

import kotlinx.serialization.Serializable

/**
 * What a sticker shows: an image the user uploaded, or one of the stickers bundled with the app,
 * named by its [id] (lowercase letters, digits, `_` and `-`, the same rule as the database).
 */
@Serializable
public sealed interface StickerArt {

    @Serializable
    public data class Uploaded(val image: ImageAttachment) : StickerArt

    @Serializable
    public data class Bundled(val id: String) : StickerArt

    /** A direct GIPHY reference; only [id] is retained in messages and the local outbox. */
    @Serializable
    public data class Giphy(val id: String) : StickerArt
}

/** The bundled sticker id rule, shared with the database check (`send_message`). */
public object StickerIds {
    public val PATTERN: Regex = Regex("^[a-z0-9][a-z0-9_-]{0,63}$")

    public fun isValid(id: String?): Boolean = id != null && PATTERN.matches(id)
}
