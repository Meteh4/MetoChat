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
    val files: List<MediaFile> = when (content) {
        is MessageContent.Image -> listOf(MediaFile.Photo(content.image))
        is MessageContent.MultiImage -> content.images.map { MediaFile.Photo(it) }
        is MessageContent.Video -> listOf(MediaFile.Video(content.video))
        is MessageContent.Audio -> listOf(MediaFile.Voice(content.audio))
        is MessageContent.AudioFile -> listOf(MediaFile.Audio(content.audio))
        is MessageContent.Text, is MessageContent.Document, is MessageContent.Location, is MessageContent.Sticker,
        is MessageContent.Poll, is MessageContent.System, is MessageContent.Reaction,
        is MessageContent.Edit, is MessageContent.Retraction, is MessageContent.PollVote,
        MessageContent.Unsupported, MessageContent.Deleted,
        // Sealed content carries no media file this device can show (ADR 0048).
        is MessageContent.Encrypted,
        -> return
    }
    for (position in files.indices.reversed()) {
        add(
            ConversationMediaItem(
                clientId = clientId,
                position = position,
                fileCount = files.size,
                file = files[position],
                senderId = senderId,
                sentAt = sentAt,
                message = message,
            ),
        )
    }
}
