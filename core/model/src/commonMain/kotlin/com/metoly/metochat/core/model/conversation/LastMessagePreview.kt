package com.metoly.metochat.core.model.conversation

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.user.UserId
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/**
 * The newest message of a conversation, as shown in the chat list.
 *
 * @property text the beginning of the message (the server shortens long messages).
 */
@Serializable
public data class LastMessagePreview(
    val id: MessageId,
    val senderId: UserId,
    val text: String,
    @Serializable(with = InstantIso8601Serializer::class)
    val sentAt: Instant,
)
