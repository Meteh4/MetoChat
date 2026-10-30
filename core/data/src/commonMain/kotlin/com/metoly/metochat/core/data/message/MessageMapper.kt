@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.data.conversation.messageKindOf
import com.metoly.metochat.core.data.local.LocalJson
import com.metoly.metochat.core.domain.message.MessageLinks
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.AudioAttachment
import com.metoly.metochat.core.model.message.AudioFileAttachment
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.DocumentAttachment
import com.metoly.metochat.core.model.message.GroupMembershipEvent
import com.metoly.metochat.core.model.message.ImageAttachment
import com.metoly.metochat.core.model.message.LinkPreview
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.message.MessagePoll
import com.metoly.metochat.core.model.message.MessagePollOption
import com.metoly.metochat.core.model.message.MessageReaction
import com.metoly.metochat.core.model.message.ReplyPreview
import com.metoly.metochat.core.model.message.StickerArt
import com.metoly.metochat.core.model.message.StickerIds
import com.metoly.metochat.core.model.message.VideoAttachment
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.message.dto.AttachmentDto
import com.metoly.metochat.core.network.message.dto.LinkPreviewDto
import com.metoly.metochat.core.network.message.dto.MessageDto
import com.metoly.metochat.core.network.message.dto.MessageKindDto
import com.metoly.metochat.core.network.message.dto.ReplyPreviewDto
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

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
    mentions = mentionedUserIds.map(::UserId).distinct(),
    linkPreview = if (deletedAt != null) null else linkPreview?.toDomain(),
)

internal fun LinkPreviewDto.toDomain(): LinkPreview? = MessageLinks.sanitizePreview(
    LinkPreview(
        url = url,
        domain = domain.orEmpty(),
        title = title,
        description = description,
        siteName = siteName,
        imageUrl = imageUrl,
        imageWidth = imageWidth,
        imageHeight = imageHeight,
    ),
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
    // Encryption is orthogonal to `kind`: an E2EE row keeps the kind of its content but
    // carries ciphertext instead of a body (ADR 0048), so it is decoded before the kind.
    if (isEncrypted) {
        return MessageContent.Encrypted(
            ciphertext = ciphertext.orEmpty(),
            nonce = nonce.orEmpty(),
            senderKeyId = senderKeyId.orEmpty(),
            kindHint = messageKindOf(kind),
            signature = signature?.takeIf { it.isNotBlank() },
            groupEpoch = groupEpoch?.takeIf { it > 0 }?.toLong(),
        )
    }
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
            // Reference-only bodies are bundled ids. Legacy GIPHY ids intentionally map to Unsupported.
            first != null -> MessageContent.Sticker(StickerArt.Uploaded(first.toImage()))
            else -> body?.takeIf { StickerIds.isValid(it) }?.let { MessageContent.Sticker(StickerArt.Bundled(it)) }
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
        MessageKindDto.SYSTEM -> body?.toGroupMembershipEvent()?.let { MessageContent.System(it) }
        else -> null
    } ?: MessageContent.Unsupported
}

/** Decodes only the stable public fields of a server-authored group-membership event. */
private fun String.toGroupMembershipEvent(): GroupMembershipEvent? {
    val payload = runCatching { LocalJson.parseToJsonElement(this) as? JsonObject }.getOrNull() ?: return null
    fun value(name: String): String? = payload[name]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)

    val kind = when (value("event")) {
        "member_added" -> GroupMembershipEvent.Kind.MemberAdded
        "member_removed" -> GroupMembershipEvent.Kind.MemberRemoved
        "member_left" -> GroupMembershipEvent.Kind.MemberLeft
        else -> return null
    }
    val actorName = value("actor_name") ?: return null
    val memberName = value("member_name") ?: return null
    return GroupMembershipEvent(kind = kind, actorName = actorName, memberName = memberName)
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
