package com.metoly.metochat.core.model.message

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import com.metoly.metochat.core.model.conversation.ConversationId
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/**
 * A message of the signed-in user that the server has not confirmed yet.
 *
 * @property createdAt device time when the user pressed send; only used for display.
 */
@Serializable
public data class OutgoingMessage(
    val clientId: ClientMessageId,
    val conversationId: ConversationId,
    val content: MessageContent,
    @Serializable(with = InstantIso8601Serializer::class)
    val createdAt: Instant,
    val status: OutgoingMessageStatus,
)

@Serializable
public sealed interface OutgoingMessageStatus {

    @Serializable
    public data object Sending : OutgoingMessageStatus

    /** Not delivered; the user can retry or discard it. */
    @Serializable
    public data class Failed(val error: MessageError) : OutgoingMessageStatus
}
