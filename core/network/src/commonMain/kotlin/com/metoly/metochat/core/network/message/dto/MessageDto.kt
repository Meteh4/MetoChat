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
 */
@Serializable
public data class MessageDto(
    @SerialName("id") val id: String,
    @SerialName("conversation_id") val conversationId: String,
    @SerialName("sender_id") val senderId: String,
    @SerialName("client_id") val clientId: String,
    @SerialName("kind") val kind: String = MessageKindDto.TEXT,
    @SerialName("body") val body: String? = null,
    @SerialName("latitude") val latitude: Double? = null,
    @SerialName("longitude") val longitude: Double? = null,
    @SerialName("location_label") val locationLabel: String? = null,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("created_at") val createdAt: Instant,
    @SerialName("attachments") val attachments: List<AttachmentDto> = emptyList(),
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
    public const val AUDIO: String = "audio"
    public const val DOCUMENT: String = "document"
    public const val LOCATION: String = "location"
}
