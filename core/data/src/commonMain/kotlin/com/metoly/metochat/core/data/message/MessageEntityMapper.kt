package com.metoly.metochat.core.data.message

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.data.local.LocalJson
import com.metoly.metochat.core.data.local.instantOfEpochMicros
import com.metoly.metochat.core.data.local.toEpochMicros
import com.metoly.metochat.core.data.paging.TimeKey
import com.metoly.metochat.core.database.entity.MessageEntity
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.message.dto.MessageCursorDto
import kotlinx.serialization.serializer
import kotlinx.serialization.SerializationException

private val log = Logger.withTag("MessageEntityMapper")

internal fun Message.toEntity(): MessageEntity = MessageEntity(
    id = id.value,
    conversationId = conversationId.value,
    senderId = senderId.value,
    clientId = clientId.value,
    sentAtMicros = sentAt.toEpochMicros(),
    contentJson = LocalJson.encodeToString(serializer<MessageContent>(), content),
)

/** Content stored by another app version that this one cannot read becomes [MessageContent.Unsupported]. */
internal fun MessageEntity.toDomain(): Message = Message(
    id = MessageId(id),
    clientId = ClientMessageId(clientId),
    conversationId = ConversationId(conversationId),
    senderId = UserId(senderId),
    content = try {
        LocalJson.decodeFromString(serializer<MessageContent>(), contentJson)
    } catch (error: SerializationException) {
        log.w(error) { "Stored message content could not be read" }
        MessageContent.Unsupported
    } catch (error: IllegalArgumentException) {
        log.w(error) { "Stored message content could not be read" }
        MessageContent.Unsupported
    },
    sentAt = instantOfEpochMicros(sentAtMicros),
)

internal fun MessageEntity.timeKey(): TimeKey = TimeKey(sentAtMicros, id)

internal fun TimeKey.toMessageCursor(): MessageCursorDto = MessageCursorDto(createdAt = instantOfEpochMicros(micros), id = id)
