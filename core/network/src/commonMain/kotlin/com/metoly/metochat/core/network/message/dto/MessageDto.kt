@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.message.dto

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import kotlin.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A row of `public.message_details` (a message with its attachments), as returned by
 * `get_messages` and `send_message`.
 *
 * @property kind a `public.message_kind` value; unknown values are newer kinds.
 * @property deletedAt set when the message was deleted for everyone (its content is gone).
 * @property updatedAt last change of the row or of what it shows (edit, deletion, reactions, quote).
 */
@Serializable
public data class MessageDto(
    @SerialName("id") val id: String,
    @SerialName("conversation_id") val conversationId: String,
    @SerialName("sender_id") val senderId: String,
    @SerialName("client_id") val clientId: String,
    @SerialName("kind") val kind: String = MessageKindDto.TEXT,
    @SerialName("body") val body: String? = null,
    @SerialName("ciphertext") val ciphertext: String? = null,
    @SerialName("nonce") val nonce: String? = null,
    @SerialName("sender_key_id") val senderKeyId: String? = null,
    @SerialName("is_encrypted") val isEncrypted: Boolean = false,
    /** Independent group-message signature (ADR 0057); null for direct and plaintext rows. */
    @SerialName("signature") val signature: String? = null,
    /** Membership epoch of a group ciphertext (ADR 0057); null for direct and plaintext rows. */
    @SerialName("group_epoch") val groupEpoch: Int? = null,
    /** Base64url encoded MlsTransportEnvelope for a serialized OpenMLS application message. */
    @SerialName("mls_transport") val mlsTransport: String? = null,
    /** Base64url GroupId binding returned by the MLS send RPC; null on legacy/view rows. */
    @SerialName("mls_group_id") val mlsGroupId: String? = null,
    /** Epoch binding returned by the MLS send RPC; null on legacy/view rows. */
    @SerialName("mls_epoch") val mlsEpoch: Long? = null,
    /** Base64url SHA-256 of the serialized MLS message returned by the MLS send RPC. */
    @SerialName("mls_message_digest") val mlsMessageDigest: String? = null,
    @SerialName("latitude") val latitude: Double? = null,
    @SerialName("longitude") val longitude: Double? = null,
    @SerialName("location_label") val locationLabel: String? = null,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("created_at") val createdAt: Instant,
    @SerialName("attachments") val attachments: List<AttachmentDto> = emptyList(),
    @SerialName("reply_to_id") val replyToId: String? = null,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("edited_at") val editedAt: Instant? = null,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("deleted_at") val deletedAt: Instant? = null,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("updated_at") val updatedAt: Instant? = null,
    @SerialName("reply_to") val replyTo: ReplyPreviewDto? = null,
    @SerialName("reactions") val reactions: List<ReactionDto> = emptyList(),
    /** Whether the signed-in user starred the message (`message_details.starred`). */
    @SerialName("starred") val starred: Boolean = false,
    /** The poll of a `poll` message (`message_details.poll`). */
    @SerialName("poll") val poll: PollDto? = null,
    /** Members this message calls by name (`message_details.mentioned_user_ids`, ADR 0040). */
    @SerialName("mentioned_user_ids") val mentionedUserIds: List<String> = emptyList(),
    /** Server-unfurled Open Graph card metadata (`message_details.link_preview`, ADR 0045). */
    @SerialName("link_preview") val linkPreview: LinkPreviewDto? = null,
)

/** Server-unfurled Open Graph / HTML preview stored in `messages.link_preview` (ADR 0045). */
@Serializable
public data class LinkPreviewDto(
    @SerialName("url") val url: String,
    @SerialName("domain") val domain: String? = null,
    @SerialName("title") val title: String? = null,
    @SerialName("description") val description: String? = null,
    @SerialName("site_name") val siteName: String? = null,
    @SerialName("image_url") val imageUrl: String? = null,
    @SerialName("image_width") val imageWidth: Int? = null,
    @SerialName("image_height") val imageHeight: Int? = null,
)

/** Response envelope returned by the `unfurl-link` Edge Function. */
@Serializable
public data class UnfurlLinkResponseDto(
    @SerialName("status") val status: String = "empty",
    @SerialName("link_preview") val linkPreview: LinkPreviewDto? = null,
)

/** `message_details.reply_to`: what a reply shows of the message it quotes. */
@Serializable
public data class ReplyPreviewDto(
    @SerialName("id") val id: String,
    @SerialName("sender_id") val senderId: String,
    @SerialName("kind") val kind: String = MessageKindDto.TEXT,
    @SerialName("body") val body: String? = null,
    @SerialName("deleted") val deleted: Boolean = false,
    @SerialName("file_name") val fileName: String? = null,
    @SerialName("duration_ms") val durationMs: Long? = null,
    @SerialName("thumbnail_path") val thumbnailPath: String? = null,
)

/** One element of `message_details.reactions`. */
@Serializable
public data class ReactionDto(
    @SerialName("user_id") val userId: String,
    @SerialName("emoji") val emoji: String,
)

/** One element of `message_details.attachments`. */
@Serializable
public data class AttachmentDto(
    @SerialName("position") val position: Int = 0,
    @SerialName("storage_path") val storagePath: String,
    @SerialName("mime_type") val mimeType: String? = null,
    @SerialName("size_bytes") val sizeBytes: Long? = null,
    @SerialName("file_name") val fileName: String? = null,
    @SerialName("width") val width: Int? = null,
    @SerialName("height") val height: Int? = null,
    @SerialName("duration_ms") val durationMs: Long? = null,
    @SerialName("thumbnail_path") val thumbnailPath: String? = null,
    @SerialName("waveform") val waveform: List<Int>? = null,
)

/** Values of the `public.message_kind` enum. */
public object MessageKindDto {
    public const val TEXT: String = "text"
    public const val IMAGE: String = "image"
    public const val MULTI_IMAGE: String = "multi_image"
    public const val VIDEO: String = "video"
    /** A voice message recorded in the app. */
    public const val AUDIO: String = "audio"

    /** A picked audio file. */
    public const val AUDIO_FILE: String = "audio_file"
    public const val DOCUMENT: String = "document"
    public const val LOCATION: String = "location"

    /** An uploaded image (one attachment) or a bundled sticker (no attachment, the body is its id). */
    public const val STICKER: String = "sticker"
    /** A poll: its body is the question, its options are in `poll`. */
    public const val POLL: String = "poll"

    /** Server-authored messages such as group membership events. */
    public const val SYSTEM: String = "system"
}

/** `message_details.poll`: the options (in order) with their votes, and the choice mode. */
@Serializable
public data class PollDto(
    @SerialName("multiple") val multiple: Boolean = false,
    @SerialName("options") val options: List<PollOptionDto> = emptyList(),
)

/** One element of [PollDto.options]. */
@Serializable
public data class PollOptionDto(
    @SerialName("id") val id: String,
    @SerialName("text") val text: String,
    @SerialName("position") val position: Int = 0,
    @SerialName("votes") val votes: Int = 0,
    @SerialName("selected") val selected: Boolean = false,
)
