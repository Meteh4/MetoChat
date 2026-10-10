package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.data.conversation.messageKindOf
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.AudioAttachment
import com.metoly.metochat.core.model.message.AudioFileAttachment
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.DocumentAttachment
import com.metoly.metochat.core.model.message.ImageAttachment
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.message.MessagePoll
import com.metoly.metochat.core.model.message.MessagePollOption
import com.metoly.metochat.core.model.message.MessageReaction
import com.metoly.metochat.core.model.message.GiphyStickerIds
import com.metoly.metochat.core.model.message.ReplyPreview
import com.metoly.metochat.core.model.message.StickerArt
import com.metoly.metochat.core.model.message.StickerIds
import com.metoly.metochat.core.model.message.VideoAttachment
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.message.dto.AttachmentDto
import com.metoly.metochat.core.network.message.dto.MessageCursorDto
import com.metoly.metochat.core.network.message.dto.MessageDto
import com.metoly.metochat.core.network.message.dto.MessageKindDto
import com.metoly.metochat.core.network.message.dto.ReplyPreviewDto

internal fun MessageDto.toDomain(): Message = Message(
    id = MessageId(id),
    clientId = ClientMessageId(clientId),
    conversationId = ConversationId(conversationId),
    senderId = UserId(senderId),
    content = if (deletedAt != null) MessageContent.Deleted else toContent(),
    sentAt = createdAt,
    replyTo = replyTo?.toDomain(),
    editedAt = editedAt,
    reactions = reactions.map { MessageReaction(userId = UserId(it.userId), emoji = it.emoji) },
    isStarred = starred,
)

/** A quote; once the quoted message was deleted for everyone it shows nothing of it. */
internal fun ReplyPreviewDto.toDomain(): ReplyPreview = if (deleted) {
    ReplyPreview(messageId = MessageId(id), senderId = UserId(senderId), kind = MessageKind.Deleted)
} else {
    ReplyPreview(
        messageId = MessageId(id),
        senderId = UserId(senderId),
        kind = messageKindOf(kind),
        text = body.orEmpty(),
        fileName = fileName,
        durationMillis = durationMs,
        thumbnail = thumbnailPath?.let { MediaSource.Remote(it) },
    )
}

/**
 * The content of a stored message. Kinds this version does not know (sent by a newer app) and
 * rows missing what their kind needs become [MessageContent.Unsupported] instead of failing the page.
 */
internal fun MessageDto.toContent(): MessageContent {
    val caption = body?.takeIf { it.isNotBlank() }
    val files = attachments.sortedBy { it.position }
    val first = files.firstOrNull()
    return when (kind) {
        MessageKindDto.TEXT -> body?.let { MessageContent.Text(it) }
        MessageKindDto.IMAGE -> first?.let { MessageContent.Image(it.toImage(), caption) }
        MessageKindDto.MULTI_IMAGE -> files.takeIf { it.isNotEmpty() }?.let { images ->
            MessageContent.MultiImage(images.map { it.toImage() }, caption)
        }
        MessageKindDto.VIDEO -> first?.let { MessageContent.Video(it.toVideo(), caption) }
        MessageKindDto.AUDIO -> first?.let { MessageContent.Audio(it.toAudio()) }
        MessageKindDto.AUDIO_FILE -> first?.let { MessageContent.AudioFile(it.toAudioFile(), caption) }
        MessageKindDto.DOCUMENT -> first?.let { MessageContent.Document(it.toDocument(), caption) }
        MessageKindDto.LOCATION -> {
            // Locals: properties of another module cannot be smart cast.
            val lat = latitude
            val lon = longitude
            if (lat != null && lon != null) MessageContent.Location(GeoPoint(lat, lon), locationLabel?.takeIf { it.isNotBlank() }) else null
        }
        MessageKindDto.STICKER -> when {
            // Uploaded stickers have one image. Reference-only bodies distinguish bundled and GIPHY ids.
            first != null -> MessageContent.Sticker(StickerArt.Uploaded(first.toImage()))
            else -> GiphyStickerIds.fromBody(body)?.let { MessageContent.Sticker(StickerArt.Giphy(it)) }
                ?: body?.takeIf { StickerIds.isValid(it) }?.let { MessageContent.Sticker(StickerArt.Bundled(it)) }
        }
        MessageKindDto.POLL -> poll?.let { details ->
            body?.let { question ->
                MessageContent.Poll(
                    MessagePoll(
                        question = question,
                        multiple = details.multiple,
                        options = details.options.sortedBy { it.position }.map { option ->
                            MessagePollOption(id = option.id, text = option.text, votes = option.votes, selected = option.selected)
                        },
                    ),
                )
            }
        }
        else -> null
    } ?: MessageContent.Unsupported
}

private fun AttachmentDto.toImage(): ImageAttachment = ImageAttachment(
    source = MediaSource.Remote(storagePath),
    width = width,
    height = height,
    sizeBytes = sizeBytes,
    mimeType = mimeType,
)

private fun AttachmentDto.toVideo(): VideoAttachment = VideoAttachment(
    source = MediaSource.Remote(storagePath),
    thumbnail = thumbnailPath?.let { MediaSource.Remote(it) },
    width = width,
    height = height,
    durationMillis = durationMs,
    sizeBytes = sizeBytes,
    mimeType = mimeType,
)

private fun AttachmentDto.toAudio(): AudioAttachment = AudioAttachment(
    source = MediaSource.Remote(storagePath),
    durationMillis = durationMs ?: 0L,
    waveform = waveform.orEmpty(),
    sizeBytes = sizeBytes,
    mimeType = mimeType,
)

private fun AttachmentDto.toAudioFile(): AudioFileAttachment = AudioFileAttachment(
    source = MediaSource.Remote(storagePath),
    fileName = fileName ?: storagePath.substringAfterLast('/'),
    durationMillis = durationMs?.takeIf { it > 0 },
    sizeBytes = sizeBytes,
    mimeType = mimeType,
)

private fun AttachmentDto.toDocument(): DocumentAttachment = DocumentAttachment(
    source = MediaSource.Remote(storagePath),
    fileName = fileName ?: storagePath.substringAfterLast('/'),
    sizeBytes = sizeBytes,
    mimeType = mimeType,
)

internal fun Message.toCursor(): MessageCursorDto = MessageCursorDto(createdAt = sentAt, id = id.value)
