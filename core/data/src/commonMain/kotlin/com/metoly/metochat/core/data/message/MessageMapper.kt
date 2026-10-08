package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.message.dto.MessageCursorDto
import com.metoly.metochat.core.network.message.dto.MessageDto

internal fun MessageDto.toDomain(): Message = Message(
    id = MessageId(id),
    clientId = ClientMessageId(clientId),
    conversationId = ConversationId(conversationId),
    senderId = UserId(senderId),
    content = MessageContent.Text(body),
    sentAt = createdAt,
)

internal fun Message.toCursor(): MessageCursorDto = MessageCursorDto(createdAt = sentAt, id = id.value)
