package com.metoly.metochat.core.model.message

/**
 * GIPHY sticker ids are carried in `messages.body` with a `giphy:` prefix. The
 * message stores only this stable provider id; rendition URLs and media bytes are
 * transient and must never enter the outbox or Supabase.
 */
public object GiphyStickerIds {

    public const val BODY_PREFIX: String = "giphy:"
    public val PATTERN: Regex = Regex("^[A-Za-z0-9_-]{1,128}$")

    public fun isValid(id: String?): Boolean = id != null && PATTERN.matches(id)

    /** Returns the GIPHY id encoded in a sticker message body, or `null` if it is not valid. */
    public fun fromBody(body: String?): String? = body
        ?.takeIf { it.startsWith(BODY_PREFIX) }
        ?.removePrefix(BODY_PREFIX)
        ?.takeIf(::isValid)

    /** The stable body representation sent to `send_message`. */
    public fun toBody(id: String): String {
        require(isValid(id)) { "Invalid GIPHY sticker id" }
        return BODY_PREFIX + id
    }
}
