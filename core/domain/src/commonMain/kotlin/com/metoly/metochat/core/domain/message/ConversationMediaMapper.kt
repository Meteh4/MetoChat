@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message

import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.ConversationMedia
import com.metoly.metochat.core.model.message.ConversationMediaItem
import com.metoly.metochat.core.model.message.MediaFile
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.user.UserId
import kotlin.time.Instant

/**
 * The photos, videos, voice messages and audio files of this timeline, newest first: unconfirmed messages (always the newest)
 * before stored ones, and the files of an album from its last to its first.
 */
internal fun MessageTimeline.toConversationMedia(): ConversationMedia {
    val items = buildList {
        for (outgoing in outgoing) {
            addMediaOf(outgoing.content, outgoing.clientId, senderId = viewerId, sentAt = outgoing.createdAt, message = null)
        }
        for (message in messages) {
            addMediaOf(message.content, message.clientId, senderId = message.senderId, sentAt = message.sentAt, message = message)
        }
    }
    return ConversationMedia(
        viewerId = viewerId,
        items = items,
        hasOlderMessages = hasOlderMessages,
        isLoaded = isLoaded,
    )
}

private fun MutableList<ConversationMediaItem>.addMediaOf(
    content: MessageContent,
    clientId: ClientMessageId,
    senderId: UserId,
    sentAt: Instant,
    message: Message?,
) {
    when (content) {
        is MessageContent.Image -> addMediaItem(
            clientId, senderId, sentAt, message, position = 0, fileCount = 1, file = MediaFile.Photo(content.image),
        )
        is MessageContent.MultiImage -> {
            val images = content.images
            val fileCount = images.size
            for (position in images.indices.reversed()) {
                addMediaItem(
                    clientId, senderId, sentAt, message,
                    position = position,
                    fileCount = fileCount,
                    file = MediaFile.Photo(images[position]),
                )
            }
        }
        is MessageContent.Video -> addMediaItem(
            clientId, senderId, sentAt, message, position = 0, fileCount = 1, file = MediaFile.Video(content.video),
        )
        is MessageContent.Audio -> addMediaItem(
            clientId, senderId, sentAt, message, position = 0, fileCount = 1, file = MediaFile.Voice(content.audio),
        )
        is MessageContent.AudioFile -> addMediaItem(
            clientId, senderId, sentAt, message, position = 0, fileCount = 1, file = MediaFile.Audio(content.audio),
        )
        is MessageContent.Text, is MessageContent.Document, is MessageContent.Location, is MessageContent.Sticker,
        is MessageContent.Poll, is MessageContent.System, MessageContent.Unsupported, MessageContent.Deleted,
        // Sealed content carries no media file this device can show (ADR 0048).
        is MessageContent.Encrypted,
        -> Unit
    }
}

private fun MutableList<ConversationMediaItem>.addMediaItem(
    clientId: ClientMessageId,
    senderId: UserId,
    sentAt: Instant,
    message: Message?,
    position: Int,
    fileCount: Int,
    file: MediaFile,
) {
    add(
        ConversationMediaItem(
            clientId = clientId,
            position = position,
            fileCount = fileCount,
            file = file,
            senderId = senderId,
            sentAt = sentAt,
            message = message,
        ),
    )
}
