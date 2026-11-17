@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.user.UserId
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/**
 * A message of the signed-in user that the server has not confirmed yet.
 *
 * Media point to files on this device ([com.metoly.metochat.core.model.media.MediaSource.Local])
 * until the server has stored the message.
 *
 * @property createdAt device time when the user pressed send; only used for display.
 * @property replyTo the message this one quotes, `null` when it is not a reply.
 * @property mentions the members of the group this message calls by name (ADR 0040).
 */
@Serializable
public data class OutgoingMessage(
    val clientId: ClientMessageId,
    val conversationId: ConversationId,
    val content: MessageContent,
    @Serializable(with = InstantIso8601Serializer::class)
    val createdAt: Instant,
    val status: OutgoingMessageStatus,
    val replyTo: ReplyPreview? = null,
    val mentions: List<UserId> = emptyList(),
    val linkPreview: LinkPreview? = null,
)

@Serializable
public sealed interface OutgoingMessageStatus {

    /** Being prepared (e.g. photos compressed) or handed to the server. */
    @Serializable
    public data object Sending : OutgoingMessageStatus

    /**
     * A file is being made ready for a while — a video trimmed or compressed (ADR 0028).
     *
     * @property progress 0..1 of that work.
     */
    @Serializable
    public data class Preparing(val progress: Float) : OutgoingMessageStatus

    /**
     * Files are being uploaded.
     *
     * @property progress 0..1 over all files of the message.
     */
    @Serializable
    public data class Uploading(val progress: Float) : OutgoingMessageStatus

    /**
     * Not delivered; the user can retry or discard it.
     *
     * [error] is the whole public explanation. Some of them are security refusals rather than
     * transport failures — [MessageError.GroupUnresolved] keeps an MLS-bound row blocked and pending
     * instead of letting it fall back to a weaker cipher (P03-048) — and none of them may be softened
     * into a silent retry with different bytes.
     */
    @Serializable
    public data class Failed(val error: MessageError) : OutgoingMessageStatus
}
