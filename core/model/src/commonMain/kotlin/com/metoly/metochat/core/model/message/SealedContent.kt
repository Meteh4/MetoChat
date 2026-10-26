@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import com.metoly.metochat.core.model.media.MediaSource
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
 * [this] content with its editable text — a text body or a caption — replaced by [text].
 *
 * A plaintext message is edited by writing the new body into its row; a sealed row has no body the
 * server could write, so the edit is made here, inside the envelope, and the result is sealed again
 * exactly like the message that was first sent (ADR 0048 §2.3).
 *
 * Kinds the UI does not offer an edit for (a voice note, a location, a sticker, a poll) come back
 * unchanged; so do rows this version cannot read.
 */
public fun MessageContent.withEditedText(text: String?): MessageContent = when (this) {
    is MessageContent.Text -> MessageContent.Text(text.orEmpty())
    is MessageContent.Image -> copy(caption = text)
    is MessageContent.MultiImage -> copy(caption = text)
    is MessageContent.Video -> copy(caption = text)
    is MessageContent.AudioFile -> copy(caption = text)
    is MessageContent.Document -> copy(caption = text)
    is MessageContent.Audio,
    is MessageContent.Location,
    is MessageContent.Sticker,
    is MessageContent.Poll,
    is MessageContent.System,
    is MessageContent.Encrypted,
    MessageContent.Deleted,
    MessageContent.Unsupported,
    -> this
}

/**
 * Whether [content] can be sealed *without* leaving part of it in the clear (ADR 0048 §2.6).
 *
 * What is refused, deliberately, is content whose plaintext lives *outside* the message row:
 *
 * - **polls** — the question and the options are written to the poll tables so the server can
 *   count the votes, which a ciphertext does not allow;
 * - **system rows, deleted placeholders, unknown kinds and already-sealed rows** — nothing to
 *   seal, or nothing this version understands.
 *
 * Everything else is sealable — including media — but only once its files are sealed too: an
 * attachment whose [MediaSource.Remote] carries a [FileKey] is ciphertext in Storage, so the whole
 * message leaks nothing. An attachment pointing at a plaintext object keeps the message refused,
 * which is exactly what stops a caption from looking private while the photo is readable by the
 * server. [MediaSource.Local] only appears in the optimistic copy on the sending device and never
 * in a sealed message, so it counts as not sealed.
 */
public val MessageContent.isSealableEndToEnd: Boolean
    get() = when (this) {
        is MessageContent.Text,
        is MessageContent.Location,
        -> true

        is MessageContent.Image -> image.source.isSealedFile
        is MessageContent.MultiImage -> images.isNotEmpty() && images.all { it.source.isSealedFile }
        is MessageContent.Video ->
            video.source.isSealedFile && (video.thumbnail == null || video.thumbnail.isSealedFile)
        is MessageContent.Audio -> audio.source.isSealedFile
        is MessageContent.AudioFile -> audio.source.isSealedFile
        is MessageContent.Document -> document.source.isSealedFile

        is MessageContent.Sticker -> when (val sticker = art) {
            is StickerArt.Bundled -> true
            is StickerArt.Uploaded -> sticker.image.source.isSealedFile
        }

        is MessageContent.Poll,
        is MessageContent.System,
        MessageContent.Unsupported,
        MessageContent.Deleted,
        is MessageContent.Encrypted,
        -> false
    }

/** True when this source is ciphertext in Storage, carrying the key that opens it. */
private val MediaSource.isSealedFile: Boolean
    get() = this is MediaSource.Remote && key != null
