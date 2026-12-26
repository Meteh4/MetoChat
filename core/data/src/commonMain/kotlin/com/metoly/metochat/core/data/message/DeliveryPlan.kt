@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.network.message.dto.CreatePollRequestDto
import com.metoly.metochat.core.network.message.dto.SendMessageRequestDto
import kotlinx.serialization.Serializable

/** A local file that must be in Storage before the message referencing it is stored. */
@Serializable
internal data class PendingUpload(
    val localUri: String,
    val remotePath: String,
    val contentType: String,
    val sizeBytes: Long,
)

/**
 * Everything needed to store one outgoing message; built once and reused by every retry.
 *
 * @property content what the sender sees until the stored copy arrives (local files).
 * @property uploads files to upload, in order; [request] references them by remote path.
 * @property scratchFiles files created for this message only (compressed photos, thumbnails, the
 *   voice recording), deleted once the message is stored or discarded.
 */
@Serializable
internal data class DeliveryPlan(
    val content: MessageContent,
    val uploads: List<PendingUpload>,
    val request: SendMessageRequestDto,
    val scratchFiles: List<String> = emptyList(),
    /** A poll is stored by `create_poll` (its options are not a message body): set for polls only. */
    val poll: CreatePollRequestDto? = null,
) {
    val totalUploadBytes: Long get() = uploads.sumOf { it.sizeBytes }
}

/** Preparing a draft failed in a way the user can act on. */
internal class MessagePreparationException(val error: MessageError, cause: Throwable? = null) :
    Exception("Preparing the message failed: $error", cause)
