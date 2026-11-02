@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import com.metoly.metochat.core.model.location.GeoPoint
import kotlinx.serialization.Serializable

/**
 * What a message carries. Ordinary chat subtypes match `public.message_kind` of the legacy
 * database. [Reaction], [Edit], [Retraction] and [PollVote] are MLS-only application events sealed
 * as opaque bytes; they never enter that table or become public kinds/sidecars. Older readers
 * must not display unknown events.
 */
@Serializable
public sealed interface MessageContent {

    @Serializable
    public data class Text(val body: String) : MessageContent

    @Serializable
    public data class Image(val image: ImageAttachment, val caption: String? = null) : MessageContent

    /** An album of 2..10 photos. */
    @Serializable
    public data class MultiImage(val images: List<ImageAttachment>, val caption: String? = null) : MessageContent

    @Serializable
    public data class Video(val video: VideoAttachment, val caption: String? = null) : MessageContent

    /** A voice message (no caption). */
    @Serializable
    public data class Audio(val audio: AudioAttachment) : MessageContent

    /** A picked audio file, played in the chat. */
    @Serializable
    public data class AudioFile(val audio: AudioFileAttachment, val caption: String? = null) : MessageContent

    @Serializable
    public data class Document(val document: DocumentAttachment, val caption: String? = null) : MessageContent

    /** A shared location; [label] is a place name or address. */
    @Serializable
    public data class Location(val point: GeoPoint, val label: String? = null) : MessageContent

    /** A sticker: shown without a bubble, never with a caption. */
    @Serializable
    public data class Sticker(val art: StickerArt) : MessageContent

    /** A poll: its question is the body of the message, its options and votes are in [poll]. */
    @Serializable
    public data class Poll(val poll: MessagePoll) : MessageContent

    /** An MLS-only mutation of an already authenticated message. It is never a timeline bubble,
     * an unencrypted server reaction row, or a standalone legacy message kind. Null removes the
     * sender's previous reaction. The receiver attributes it to the signed MLS credential. */
    @Serializable
    public data class Reaction(val targetMessageId: MessageId, val emoji: String?) : MessageContent

    /** MLS-only text/caption replacement. Null removes a caption; a text body cannot be null.
     * File keys and paths stay in the original sealed message, not in the edit event. */
    @Serializable
    public data class Edit(val targetMessageId: MessageId, val newText: String?) : MessageContent

    /** MLS-only, signer-attributed delete-for-everyone event. The original encrypted row and
     * media objects remain in protected history; this is a visible tombstone, not key erasure. */
    @Serializable
    public data class Retraction(val targetMessageId: MessageId) : MessageContent

    /** An MLS-only replacement ballot. The signed MLS credential supplies the voter; an empty
     * selection withdraws their vote. This is never a standalone bubble or a legacy poll RPC. */
    @Serializable
    public data class PollVote(val targetMessageId: MessageId, val optionIds: List<String>) : MessageContent

    /** Legacy server-authored membership activity or a native-authenticated MLS title change. */
    @Serializable
    public data class System(val event: GroupMembershipEvent) : MessageContent

    /** A kind this app version does not know yet. */
    @Serializable
    public data object Unsupported : MessageContent

    /** The sender deleted the message for everyone; only a placeholder remains. */
    @Serializable
    public data object Deleted : MessageContent

    /** E2EE ciphertext (ADR 0048). Plaintext is never stored or transmitted; only ciphertext +
     * nonce + sender key id travel to Supabase, decrypted client-side per conversation. */
    @Serializable
    public data class Encrypted(
        val ciphertext: String,
        val nonce: String,
        val senderKeyId: String,
        /** Untrusted public kind metadata; content must still be authenticated after opening. */
        val kindHint: MessageKind? = null,
        /**
         * The independent group-message signature (ADR 0057); `null` for a direct sealed message.
         * A group ciphertext without it must never be shown as authentic.
         */
        val signature: String? = null,
        /** The membership epoch the group key belonged to; `null` for a direct sealed message. */
        val groupEpoch: Long? = null,
    ) : MessageContent
}

/** The [MessageKind] of this content. */
public val MessageContent.kind: MessageKind
    get() = when (this) {
        is MessageContent.Text -> MessageKind.Text
        is MessageContent.Image -> MessageKind.Image
        is MessageContent.MultiImage -> MessageKind.MultiImage
        is MessageContent.Video -> MessageKind.Video
        is MessageContent.Audio -> MessageKind.Audio
        is MessageContent.AudioFile -> MessageKind.AudioFile
        is MessageContent.Document -> MessageKind.Document
        is MessageContent.Location -> MessageKind.Location
        is MessageContent.Sticker -> MessageKind.Sticker
        is MessageContent.Poll -> MessageKind.Poll
        // Protected application events, not public kinds or plaintext sidecars.
        is MessageContent.Reaction, is MessageContent.Edit, is MessageContent.Retraction,
        is MessageContent.PollVote -> MessageKind.System
        is MessageContent.System -> MessageKind.System
        MessageContent.Unsupported -> MessageKind.Unsupported
        MessageContent.Deleted -> MessageKind.Deleted
        is MessageContent.Encrypted -> MessageKind.Encrypted
    }
