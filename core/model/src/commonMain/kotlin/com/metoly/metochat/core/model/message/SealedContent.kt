@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import com.metoly.metochat.core.model.media.FileKey
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.user.UserId
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The payload a sealed message carries on the inside (ADR 0048 §2.3).
 *
 * The server stores one opaque `ciphertext` per message and never learns what is in it, so the
 * *shape* of the message — a text, a caption, a shared location, a sticker — has to travel inside
 * the ciphertext too. This object is that envelope: a one-byte format version followed by the JSON
 * of the whole [MessageContent], sealed by `CryptoPlatform.encryptSession`.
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

    // MLS has no legacy plaintext or forward-compatible unverified metadata fallback.
    private val mlsJson = Json { encodeDefaults = true; ignoreUnknownKeys = false }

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
        public data class Content(
            public val content: MessageContent,
            /** MLS-only authenticated quote. Never read this from a server column. */
            public val replyTo: ReplyPreview? = null,
            /** MLS-only authenticated group mentions. Never read this from a server column. */
            public val mentions: List<UserId> = emptyList(),
        ) : Opened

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
    public fun encode(content: MessageContent, context: Context): ByteArray {
        val body = json.encodeToString(
            Bound.serializer(),
            Bound(conversationId = context.conversationId, clientId = context.clientId, content = content),
        ).encodeToByteArray()
        return ByteArray(body.size + 1).also { enveloped ->
            enveloped[0] = VERSION_BOUND
            body.copyInto(enveloped, destinationOffset = 1)
        }
    }

    /** MLS-only v2 inner payload. The quote and mentions travel INSIDE the MLS ciphertext;
     * no plaintext reply snippet, coordinates, emoji or group mention is sent to old RPCs.
     * The Rust store authenticates the same exact conversation/client fields and version byte.
     * Do not include an unencrypted media path or local thumbnail in an MLS quote. */
    public fun encodeMls(
        content: MessageContent, context: Context,
        replyTo: ReplyPreview? = null, mentions: List<UserId> = emptyList(),
    ): ByteArray {
        require(context.conversationId.isNotBlank() && !context.clientId.isNullOrBlank())
        require(replyTo?.thumbnail == null) { "An MLS quote cannot reference unsealed media" }
        // Preserve the exact plaintext of an already prepared text attempt across an app update:
        // the native protected outbox refuses to re-encrypt a changed draft under the same ID.
        if (replyTo == null && mentions.isEmpty()) return encode(content, context)
        val body = mlsJson.encodeToString(MlsBound.serializer(), MlsBound(
            conversationId = context.conversationId, clientId = context.clientId,
            content = content, replyTo = replyTo, mentions = mentions,
        )).encodeToByteArray()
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
        if (plaintext.isEmpty() || plaintext[0] != VERSION_BOUND) return openLegacy(plaintext)
        return openBound(plaintext, context, strict = false)
    }

    /** MLS has no pre-v2 message history. Unlike [open], reject raw text, v1 payloads and a v2
     * envelope without the exact client ID. Only native-authenticated plaintext may reach here. */
    public fun openMls(plaintext: ByteArray, context: Context): Opened {
        if (context.clientId.isNullOrBlank() || context.conversationId.isBlank() ||
            plaintext.firstOrNull() != VERSION_BOUND
        ) return Opened.Refused("MLS content must have a bound v2 envelope")
        val bound = runCatching {
            mlsJson.decodeFromString(MlsBound.serializer(), plaintext.decodeToString(startIndex = 1))
        }.getOrNull() ?: return Opened.Refused("MLS inner payload could not be read")
        if (bound.conversationId != context.conversationId || bound.clientId != context.clientId) {
            return Opened.Refused("MLS content was sealed for another message")
        }
        if (bound.replyTo?.thumbnail != null) return Opened.Refused("Unsealed MLS quote media")
        return Opened.Content(bound.content, bound.replyTo, bound.mentions)
    }

    private fun openBound(plaintext: ByteArray, context: Context, strict: Boolean): Opened {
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
        if (strict && bound.clientId != context.clientId ||
            !strict && context.clientId != null && bound.clientId != null && bound.clientId != context.clientId
        ) {
            return Opened.Refused("sealed for another message")
        }
        return Opened.Content(bound.content)
    }

    /**
     * The content inside a payload of an earlier version, or raw text from a build that sealed the
     * text alone.
     */
    private fun openLegacy(plaintext: ByteArray): Opened {
        if (plaintext.firstOrNull() != VERSION_CONTENT) {
            return Opened.RawText(plaintext.decodeToString())
        }
        val content = runCatching {
            json.decodeFromString(
                MessageContent.serializer(),
                plaintext.decodeToString(startIndex = 1),
            )
        }.getOrNull() ?: return Opened.Refused("the envelope could not be read")
        return Opened.Content(content)
    }

    /** Version 2: the message this payload belongs to, and what it carries. */
    @Serializable
    private data class Bound(
        val conversationId: String,
        val clientId: String? = null,
        val content: MessageContent,
    )

    /** The same bound v2 wire accepted by the native store, with encrypted MLS-only metadata. */
    @Serializable
    private data class MlsBound(
        val conversationId: String,
        val clientId: String?,
        val content: MessageContent,
        val replyTo: ReplyPreview? = null,
        val mentions: List<UserId> = emptyList(),
    )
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
    is MessageContent.Reaction,
    is MessageContent.Edit,
    is MessageContent.Retraction,
    is MessageContent.PollVote,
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
        is MessageContent.Reaction,
        is MessageContent.Edit,
        is MessageContent.Retraction,
        is MessageContent.PollVote,
        MessageContent.Unsupported,
        MessageContent.Deleted,
        is MessageContent.Encrypted,
        -> false
    }

/** True when this source is ciphertext in Storage, carrying the key that opens it. */
private val MediaSource.isSealedFile: Boolean
    get() = this is MediaSource.Remote && key != null
