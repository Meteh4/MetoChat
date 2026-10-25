@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import kotlinx.serialization.json.Json

/**
 * The payload a sealed message carries on the inside (ADR 0048 §2.3).
 *
 * The server stores one opaque `ciphertext` per message and never learns what is in it, so the
 * *shape* of the message — a text, a caption, a shared location, a sticker — has to travel inside
 * the ciphertext too. This object is that envelope: a one-byte format version followed by the
 * JSON of the whole [MessageContent], sealed by `CryptoPlatform.encryptSession`.
 *
 * The version byte is also what keeps the wire format honest: a payload that does not start with
 * it is *not* an envelope, so a message sealed by an earlier build as raw text still opens (see
 * [decode] returning `null`) instead of failing as a corrupt row.
 */
public object SealedContent {

    /** Envelope version. Bump it when the layout of [encode] changes. */
    private const val VERSION: Byte = 1

    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    /** [content] as the plaintext bytes to seal. */
    public fun encode(content: MessageContent): ByteArray {
        val body = json.encodeToString(MessageContent.serializer(), content).encodeToByteArray()
        return ByteArray(body.size + 1).also { enveloped ->
            enveloped[0] = VERSION
            body.copyInto(enveloped, destinationOffset = 1)
        }
    }

    /**
     * The content inside [plaintext], or `null` when [plaintext] is not an envelope at all — a
     * message sealed by a build that encrypted the text alone, which the caller reads as
     * [MessageContent.Text].
     */
    public fun decode(plaintext: ByteArray): MessageContent? {
        if (plaintext.isEmpty() || plaintext[0] != VERSION) return null
        return runCatching {
            json.decodeFromString(
                MessageContent.serializer(),
                plaintext.decodeToString(startIndex = 1),
            )
        }.getOrNull()
    }
}

/**
 * Whether [content] can be sealed *without* leaving part of it in the clear (ADR 0048 §2.6).
 *
 * What is already possible is everything the server only ever sees as text: the body, a caption,
 * a shared location, a sticker sent by its bundled id.
 *
 * What is refused, deliberately, is everything whose plaintext lives *outside* the message row:
 *
 * - **files** (photos, videos, voice notes, documents, uploaded stickers) — the bytes sit in the
 *   Storage bucket unencrypted, so sealing the caption alone would pretend to hide something that
 *   the server can still read;
 * - **polls** — the question and the options are written to the poll tables so the server can
 *   count the votes.
 *
 * A conversation that is E2EE therefore fails such a send visibly (`MessageError.EncryptionFailed`)
 * instead of falling back to plaintext.
 */
public val MessageContent.isSealableEndToEnd: Boolean
    get() = when (this) {
        is MessageContent.Text,
        is MessageContent.Location,
        -> true

        is MessageContent.Sticker -> art is StickerArt.Bundled

        else -> false
    }
