@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.message.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Arguments of `send_message` besides the conversation and client ids.
 *
 * @property kind a [MessageKindDto] value.
 * @property body text, or the caption of a media message.
 * @property attachments uploaded files in display order.
 * @property replyToId the message being quoted.
 * @property mentions the members a group text message calls by name (ADR 0040).
 */
@Serializable
public data class SendMessageRequestDto(
    val kind: String,
    val body: String? = null,
    val attachments: List<NewAttachmentDto> = emptyList(),
    val location: NewLocationDto? = null,
    val replyToId: String? = null,
    val mentions: List<String> = emptyList(),
    val suppressLinkPreview: Boolean = false,
)

/** An uploaded file referenced by `send_message` (`p_attachments` element). */
@Serializable
public data class NewAttachmentDto(
    @SerialName("path") val path: String,
    @SerialName("file_name") val fileName: String? = null,
    @SerialName("width") val width: Int? = null,
    @SerialName("height") val height: Int? = null,
    @SerialName("duration_ms") val durationMs: Long? = null,
    @SerialName("thumbnail_path") val thumbnailPath: String? = null,
    @SerialName("waveform") val waveform: List<Int>? = null,
)

/** `p_location` of `send_message`. */
@Serializable
public data class NewLocationDto(
    @SerialName("latitude") val latitude: Double,
    @SerialName("longitude") val longitude: Double,
    @SerialName("label") val label: String? = null,
)
