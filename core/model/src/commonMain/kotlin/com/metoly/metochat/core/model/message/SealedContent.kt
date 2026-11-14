@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.media.FileKey
import com.metoly.metochat.core.model.media.MediaSource
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The payload a sealed message carries on the inside (ADR 0048 §2.3).
 *
 * The server stores one opaque `ciphertext` per message and never learns what is in it, so the
 * *shape* of the message — a text, a caption, a shared location, a sticker — has to travel inside
 * the ciphertext too. This object is that envelope: a one-byte format version followed by the JSON
 * of the whole [MessageContent], sealed by `CryptoPlatform.encryptSession`. A reply also carries
 * its quoted preview in the envelope. Only the quoted id is server-visible; neither its text nor
 * a media key is exposed in the reply metadata.
 *
 * **The envelope also says which message it is.** Version 2 carries the conversation and the
 * client id it was sealed for, and [open] refuses a payload that names a different one. The
 * ciphertext is only authenticated against its own header, so without this a server could move a
 * valid row into another conversation (the copy of my own message it can read back would then
 * appear as something I wrote there) or re-deliver an old payload under a fresh client id and have
 * the timeline show it again (review 2026-10-26, F-14 and F-15). The binding lives *inside* the
 * authenticated plaintext, so it cannot be edited without failing the AEAD, and the wire format of
 * the envelope — the header that is the associated data — does not change.
 *
 * Version 1 (a payload sealed before this change) still opens, and cannot be checked: the format it
 * was written in simply does not say which message it belongs to. That is a known, recorded
 * limitation for history sealed by an earlier build, not a hole the new format leaves.
 *
 * The version byte is also what keeps all of this honest: a payload that does not start with it is
 * *not* an envelope, so a message sealed by an even earlier build as raw text still opens (see
 * [Opened.RawText]) instead of failing as a corrupt row.
 */
public object SealedContent {

    /** Envelope version of a payload that carries the content alone. Read-only today. */
    private const val VERSION_CONTENT: Byte = 1

    /** Envelope version that also carries the message it was sealed for. Bumped from v1. */
    private const val VERSION_BOUND: Byte = 2

    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    /**
     * What a payload is sealed for: the conversation it belongs to, and — when the caller knows it
     * — the message inside it.
     *
     * [clientId] stays `null` where only the message id is at hand (the chat-list preview keeps no
     * client id), and then only the conversation is checked.
     */
    public data class Context(
        public val conversationId: String,
        public val clientId: String? = null,
    )

    /** What [open] found inside a payload. */
    public sealed interface Opened {

        /** The content the sender sealed. */
        public data class Content(public val content: MessageContent, public val replyTo: ReplyPreview? = null) : Opened

        /**
         * Not an envelope at all: raw text, sealed by a build from before the envelope existed. The
         * caller shows it as the message body, which is what it is.
         */
        public data class RawText(public val text: String) : Opened

        /**
         * An envelope this must not be used as: it names another conversation or message, or it is
         * damaged. The caller refuses it instead of showing somebody else's content as this one.
         */
        public data class Refused(public val reason: String) : Opened
    }

    /**
     * [content] as the plaintext bytes to seal, bound to [context] so it can only ever be used for
     * that message in that conversation.
     */
    public fun encode(content: MessageContent, context: Context, replyTo: ReplyPreview? = null): ByteArray {
        val body = json.encodeToString(
            Bound.serializer(),
            Bound(
                conversationId = context.conversationId,
                clientId = context.clientId,
                content = content,
                // Quoting a photo must not grant recipients access to the old file key just to
                // show a thumbnail. Its text and file name are safe *inside* this ciphertext.
                replyTo = replyTo?.copy(
                    text = replyTo.text.take(ReplyPreviewDefaults.MAX_TEXT_LENGTH),
                    fileName = replyTo.fileName?.take(ReplyPreviewDefaults.MAX_TEXT_LENGTH),
                    thumbnail = null,
                ),
            ),
        ).encodeToByteArray()
        return ByteArray(body.size + 1).also { enveloped ->
            enveloped[0] = VERSION_BOUND
            body.copyInto(enveloped, destinationOffset = 1)
        }
    }

    /**
     * The content inside [plaintext], checked against the message it is being used for.
     *
     * A payload of an earlier version cannot be checked and is returned as [Opened.Content];
     * anything that names a different conversation or client id is [Opened.Refused].
     */
    public fun open(plaintext: ByteArray, context: Context): Opened {
        if (plaintext.isEmpty() || plaintext[0] != VERSION_BOUND) return openLegacy(plaintext, context)

        val bound = runCatching {
            json.decodeFromString(
                Bound.serializer(),
                plaintext.decodeToString(startIndex = 1),
            )
        }.getOrElse { error ->
            // A v2 payload that will not parse is ours and damaged: never fall back to raw text.
            return Opened.Refused("the envelope could not be read: ${error.message}")
        }

        if (bound.conversationId != context.conversationId) {
            return Opened.Refused("sealed for another conversation")
        }
        if (context.clientId != null && bound.clientId != null && bound.clientId != context.clientId) {
            return Opened.Refused("sealed for another message")
        }
        return checked(Opened.Content(bound.content, bound.replyTo), context)
    }

    /**
     * [opened] once every file it names was checked against the conversation it is being opened **for** (P06-014).
     *
     * A v2 attachment manifest carries the conversation it was sealed for inside its own tag, so a manifest copied out of
     * another conversation is still a perfectly valid manifest — of that other conversation. The downloader cannot notice:
     * the object, the key and the digest all belong together. What an open does know is which conversation it is opening
     * for, which is exactly what the manifest has to agree with.
     *
     * The check sits here, in the one function every reader goes through — the chat, the media viewer, the gallery, search,
     * starred messages, the notification preview and the export — rather than at each of them, because a check that each
     * caller has to remember is one a new caller forgets. A version one manifest makes no claim about a conversation and is
     * not refused: it is not evidence of anything being wrong, only of a message older than the binding.
     */
    private fun checked(opened: Opened.Content, context: Context): Opened {
        val outside = opened.content.manifestsSealedOutside(ConversationId(context.conversationId))
        return if (outside.isEmpty()) {
            opened
        } else {
            Opened.Refused("a file of this message was sealed for another conversation")
        }
    }

    /**
     * The content inside a payload of an earlier version, or raw text from a build that sealed the
     * text alone.
     */
    private fun openLegacy(plaintext: ByteArray, context: Context): Opened {
        if (plaintext.firstOrNull() != VERSION_CONTENT) {
            return Opened.RawText(plaintext.decodeToString())
        }
        val content = runCatching {
            json.decodeFromString(
                MessageContent.serializer(),
                plaintext.decodeToString(startIndex = 1),
            )
        }.getOrNull() ?: return Opened.Refused("the envelope could not be read")
        return checked(Opened.Content(content), context)
    }

    /** Version 2: the bound message, its content, and an optional encrypted quote snapshot. */
    @Serializable
    private data class Bound(
        val conversationId: String,
        val clientId: String? = null,
        val content: MessageContent,
        val replyTo: ReplyPreview? = null,
    )
}

/**
 * Applies an authenticated opening to a server row. The link is server metadata; a sealed quote
 * may replace its generic preview only if the target id and sender still agree. A mismatched link
 * is hidden rather than attributing the reply to an unrelated message. A server deletion wins over
 * an older sealed snapshot, and a missing link never becomes a fabricated reply.
 */
public fun Message.withOpenedContent(opening: SealedContent.Opened.Content): Message {
    val current = replyTo
    val sealed = opening.replyTo
    val quote = when {
        current == null || sealed == null -> current
        sealed.messageId != current.messageId || sealed.senderId != current.senderId -> null
        current.kind == MessageKind.Deleted -> current
        else -> sealed
    }
    return copy(content = opening.content, replyTo = quote)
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
 * Poll contents can be sealed; encrypted ballots travel separately and are tallied on-device.
 * System rows, deleted placeholders, unknown kinds and already-sealed rows are refused: there is
 * nothing to seal, or nothing this version understands.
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
        is MessageContent.Poll,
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

        is MessageContent.System,
        MessageContent.Unsupported,
        MessageContent.Deleted,
        is MessageContent.Encrypted,
        -> false
    }

/** True when this source is ciphertext in Storage, carrying the key that opens it. */
private val MediaSource.isSealedFile: Boolean
    get() = this is MediaSource.Remote && key != null
