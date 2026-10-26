@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.data.local.LocalJson
import com.metoly.metochat.core.data.local.instantOfEpochMicros
import com.metoly.metochat.core.data.local.toEpochMicros
import com.metoly.metochat.core.data.paging.TimeKey
import com.metoly.metochat.core.database.entity.MessageEntity
import com.metoly.metochat.core.domain.message.MessageLinks
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.LinkPreview
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageCursor
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageReaction
import com.metoly.metochat.core.model.message.ReplyPreview
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.message.dto.MessageCursorDto
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.serializer

private val log = Logger.withTag("MessageEntityMapper")

internal fun Message.toEntity(): MessageEntity {
    // `content` is a public property of another module, so it cannot be smart cast; cast once.
    val encrypted = content as? MessageContent.Encrypted
    return MessageEntity(
        id = id.value,
        conversationId = conversationId.value,
        senderId = senderId.value,
        clientId = clientId.value,
        sentAtMicros = sentAt.toEpochMicros(),
        contentJson = LocalJson.encodeToString(serializer<MessageContent>(), content),
        replyJson = replyTo?.let { LocalJson.encodeToString(ReplyPreview.serializer(), it) },
        editedAtMicros = editedAt?.toEpochMicros(),
        reactionsJson = reactions.takeIf { it.isNotEmpty() }?.let { LocalJson.encodeToString(ReactionsSerializer, it) },
        isStarred = isStarred,
        mentionsJson = mentions.takeIf { it.isNotEmpty() }?.let { LocalJson.encodeToString(MentionsSerializer, it) },
        linkPreviewJson = linkPreview?.let { LocalJson.encodeToString(LinkPreview.serializer(), it) },
        ciphertext = encrypted?.ciphertext,
        nonce = encrypted?.nonce,
        senderKeyId = encrypted?.senderKeyId,
        isEncrypted = encrypted != null,
    )
}

private val ReactionsSerializer = ListSerializer(MessageReaction.serializer())
private val MentionsSerializer = ListSerializer(UserId.serializer())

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
    replyTo = replyJson?.let { json -> decodeOrNull { LocalJson.decodeFromString(ReplyPreview.serializer(), json) } },
    editedAt = editedAtMicros?.let(::instantOfEpochMicros),
    reactions = reactionsJson?.let { json -> decodeOrNull { LocalJson.decodeFromString(ReactionsSerializer, json) } }.orEmpty(),
    isStarred = isStarred,
    mentions = mentionsJson?.let { json -> decodeOrNull { LocalJson.decodeFromString(MentionsSerializer, json) } }.orEmpty(),
    linkPreview = linkPreviewJson
        ?.let { json -> decodeOrNull { LocalJson.decodeFromString(LinkPreview.serializer(), json) } }
        ?.let(MessageLinks::sanitizePreview),
)

/** Optional parts stored by another app version that this one cannot read are left out. */
private inline fun <T> decodeOrNull(decode: () -> T): T? = try {
    decode()
} catch (error: SerializationException) {
    log.w(error) { "A stored message detail could not be read" }
    null
} catch (error: IllegalArgumentException) {
    log.w(error) { "A stored message detail could not be read" }
    null
}

internal fun MessageEntity.timeKey(): TimeKey = TimeKey(sentAtMicros, id)

internal fun TimeKey.toMessageCursor(): MessageCursorDto = MessageCursorDto(createdAt = instantOfEpochMicros(micros), id = id)

/** The keyset position of a message search, as the server reads it. */
internal fun MessageCursor.toCursorDto(): MessageCursorDto = MessageCursorDto(createdAt = sentAt, id = messageId.value)
