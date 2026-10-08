package com.metoly.metochat.core.model.message

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.user.UserId
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/**
 * A message stored on the server.
 *
 * @property sentAt server time; messages are ordered by ([sentAt], [id]).
 */
@Serializable
public data class Message(
    val id: MessageId,
    val clientId: ClientMessageId,
    val conversationId: ConversationId,
    val senderId: UserId,
    val content: MessageContent,
    @Serializable(with = InstantIso8601Serializer::class)
    val sentAt: Instant,
)
