package com.metoly.metochat.feature.chat.impl.ui.model

import com.metoly.metochat.core.model.message.ImageAttachment
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessagePoll
import com.metoly.metochat.core.model.message.MessageReaction
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.OutgoingMessageStatus
import com.metoly.metochat.core.model.message.ReplyPreview
import com.metoly.metochat.core.model.message.StickerArt
import com.metoly.metochat.core.model.message.isDeleted
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.core.ui.time.MetoDateTimeFormatter
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/** Consecutive messages of one sender closer than this are drawn as one group. */
internal val MessageGroupWindow: Duration = 5.minutes

private class Entry(
    val key: String,
    val clientId: String,
    val messageId: String?,
    val senderKey: String,
    val body: MessageBodyUi,
    val sentAt: Instant,
    val date: LocalDate,
    val time: String,
    val isMine: Boolean,
    val status: MessageStatusUi?,
    val uploadProgress: Float?,
    val reply: ReplyUi?,
    val isEdited: Boolean,
    val isStarred: Boolean,
    val reactions: ImmutableList<ReactionUi>,
)

/**
 * Turns a [MessageTimeline] into list rows, **newest first** (the list uses `reverseLayout`):
 * unconfirmed messages, then stored ones, with a [DaySeparatorUi] after the oldest message of
 * every day (above it on screen) and bubble grouping. Runs off the main thread in the ViewModel.
 *
 * @param peerLastReadAt the direct peer—or, in a group, every other member—has read messages sent
 *   at or before this instant.
 */
internal fun buildChatItems(
    timeline: MessageTimeline,
    peerLastReadAt: Instant?,
    timeZone: TimeZone,
    today: LocalDate,
    senderNames: Map<String, String> = emptyMap(),
): ImmutableList<ChatItemUi> {
    val viewer = timeline.viewerId.value
    val entries = ArrayList<Entry>(timeline.outgoing.size + timeline.messages.size)

    timeline.outgoing.forEach { message ->
        entries += entry(
            key = "$viewer:${message.clientId.value}",
            clientId = message.clientId.value,
            messageId = null,
            senderKey = viewer,
            body = message.content.toBodyUi(),
            sentAt = message.createdAt,
            isMine = true,
            status = when (message.status) {
                OutgoingMessageStatus.Sending, is OutgoingMessageStatus.Uploading -> MessageStatusUi.Sending
                is OutgoingMessageStatus.Failed -> MessageStatusUi.Failed
            },
            uploadProgress = (message.status as? OutgoingMessageStatus.Uploading)?.progress,
            reply = message.replyTo?.toReplyUi(timeline.viewerId, senderNames),
            isEdited = false,
            isStarred = false,
            reactions = persistentListOf(),
            timeZone = timeZone,
        )
    }
    timeline.messages.forEach { message ->
        val isMine = message.senderId.value == viewer
        entries += entry(
            key = "${message.senderId.value}:${message.clientId.value}",
            clientId = message.clientId.value,
            messageId = message.id.value,
            senderKey = message.senderId.value,
            body = message.content.toBodyUi(),
            sentAt = message.sentAt,
            isMine = isMine,
            status = when {
                !isMine -> null
                peerLastReadAt != null && message.sentAt <= peerLastReadAt -> MessageStatusUi.Seen
                else -> MessageStatusUi.Sent
            },
            uploadProgress = null,
            // A deleted message keeps neither its quote nor its reactions.
            reply = if (message.isDeleted) null else message.replyTo?.toReplyUi(timeline.viewerId, senderNames),
            isEdited = message.editedAt != null && !message.isDeleted,
            isStarred = message.isStarred,
            reactions = if (message.isDeleted) persistentListOf() else message.reactions.toReactionUi(timeline.viewerId),
            timeZone = timeZone,
        )
    }

    val items = ArrayList<ChatItemUi>(entries.size + entries.size / 4)
    // Keys must be unique in a LazyColumn; guard against clock skew and malformed data.
    val usedKeys = HashSet<String>()
    entries.forEachIndexed { index, entry ->
        val newer = entries.getOrNull(index - 1)
        val older = entries.getOrNull(index + 1)
        if (usedKeys.add(entry.key)) {
            val systemEvent = entry.body as? MessageBodyUi.System
            if (systemEvent != null) {
                items += GroupEventItemUi(
                    key = entry.key,
                    event = systemEvent.event,
                    time = entry.time,
                    isMine = entry.isMine,
                )
            } else {
                items += MessageItemUi(
                    key = entry.key,
                    clientId = entry.clientId,
                    messageId = entry.messageId,
                    body = entry.body,
                    time = entry.time,
                    isMine = entry.isMine,
                    senderName = if (entry.isMine) null else senderNames[entry.senderKey],
                    status = entry.status,
                    uploadProgress = entry.uploadProgress,
                    reply = entry.reply,
                    isEdited = entry.isEdited,
                    isStarred = entry.isStarred,
                    reactions = entry.reactions,
                    isFirstInGroup = older == null || !isSameGroup(older = older, newer = entry),
                    isLastInGroup = newer == null || !isSameGroup(older = entry, newer = newer),
                )
            }
        }
        // The oldest loaded message only starts a day if nothing older exists.
        val startsDay = if (older == null) !timeline.hasOlderMessages else older.date != entry.date
        val separatorKey = "day:${entry.date}"
        if (startsDay && usedKeys.add(separatorKey)) {
            items += DaySeparatorUi(key = separatorKey, label = MetoDateTimeFormatter.dayHeading(entry.date, today))
        }
    }
    return items.toImmutableList()
}

private fun entry(
    key: String,
    clientId: String,
    messageId: String?,
    senderKey: String,
    body: MessageBodyUi,
    sentAt: Instant,
    isMine: Boolean,
    status: MessageStatusUi?,
    uploadProgress: Float?,
    reply: ReplyUi?,
    isEdited: Boolean,
    isStarred: Boolean,
    reactions: ImmutableList<ReactionUi>,
    timeZone: TimeZone,
): Entry = Entry(
    key = key,
    clientId = clientId,
    messageId = messageId,
    senderKey = senderKey,
    body = body,
    sentAt = sentAt,
    date = MetoDateTimeFormatter.localDate(sentAt, timeZone),
    time = MetoDateTimeFormatter.time(sentAt, timeZone),
    isMine = isMine,
    status = status,
    uploadProgress = uploadProgress,
    reply = reply,
    isEdited = isEdited,
    isStarred = isStarred,
    reactions = reactions,
)

private fun isSameGroup(older: Entry, newer: Entry): Boolean =
    older.body !is MessageBodyUi.System && newer.body !is MessageBodyUi.System &&
        older.senderKey == newer.senderKey &&
        older.date == newer.date &&
        (newer.sentAt - older.sentAt).absoluteValue <= MessageGroupWindow

internal fun MessageContent.toBodyUi(): MessageBodyUi = when (this) {
    is MessageContent.Text -> MessageBodyUi.Text(body)
    is MessageContent.Image -> MessageBodyUi.Images(persistentListOf(image.toImageUi()), caption)
    is MessageContent.MultiImage -> MessageBodyUi.Images(images.map { it.toImageUi() }.toImmutableList(), caption)
    is MessageContent.Video -> MessageBodyUi.Video(
        source = video.source,
        thumbnail = video.thumbnail,
        aspectRatio = aspectRatio(video.width, video.height),
        durationLabel = video.durationMillis?.let(MediaFormatter::duration),
        caption = caption,
    )
    is MessageContent.Audio -> MessageBodyUi.Audio(
        source = audio.source,
        durationMillis = audio.durationMillis,
        waveform = audio.waveform.toImmutableList(),
    )
    is MessageContent.AudioFile -> MessageBodyUi.AudioFile(
        source = audio.source,
        fileName = audio.fileName,
        durationMillis = audio.durationMillis,
        details = documentDetails(audio.fileName, audio.sizeBytes),
        caption = caption,
    )
    is MessageContent.Document -> MessageBodyUi.Document(
        source = document.source,
        fileName = document.fileName,
        details = documentDetails(document.fileName, document.sizeBytes),
        caption = caption,
    )
    is MessageContent.Location -> MessageBodyUi.Location(point.latitude, point.longitude, label)
    is MessageContent.Sticker -> MessageBodyUi.Sticker(art.toStickerUi())
    is MessageContent.Poll -> MessageBodyUi.Poll(poll.toPollUi())
    is MessageContent.System -> MessageBodyUi.System(event)
    MessageContent.Unsupported -> MessageBodyUi.Unsupported
    MessageContent.Deleted -> MessageBodyUi.Deleted
}

/** The quote shown above a reply (and in the composer while replying). */
internal fun ReplyPreview.toReplyUi(
    viewerId: UserId,
    senderNames: Map<String, String> = emptyMap(),
): ReplyUi = ReplyUi(
    messageId = messageId.value,
    isFromMe = senderId == viewerId,
    senderName = if (senderId == viewerId) null else senderNames[senderId.value],
    kind = kind,
    text = text,
    detail = fileName ?: durationMillis?.let(MediaFormatter::duration),
    thumbnail = thumbnail,
)

/** Groups reactions by emoji, in the order each emoji was first given. */
internal fun List<MessageReaction>.toReactionUi(viewerId: UserId): ImmutableList<ReactionUi> {
    if (isEmpty()) return persistentListOf()
    return groupBy { it.emoji }
        .map { (emoji, reactions) -> ReactionUi(emoji = emoji, count = reactions.size, isMine = reactions.any { it.userId == viewerId }) }
        .toImmutableList()
}

private fun ImageAttachment.toImageUi(): ImageUi = ImageUi(source = source, aspectRatio = aspectRatio(width, height))

private fun aspectRatio(width: Int?, height: Int?): Float? =
    if (width != null && height != null && width > 0 && height > 0) width.toFloat() / height else null

/** "PDF · 1.2 MB"; parts that are unknown are left out. */
internal fun documentDetails(fileName: String, sizeBytes: Long?): String {
    val dot = fileName.lastIndexOf('.')
    val extension = if (dot > 0 && dot < fileName.lastIndex) fileName.substring(dot + 1).uppercase() else null
    return listOfNotNull(
        extension?.takeIf { it.length <= MAX_EXTENSION_LABEL_LENGTH },
        sizeBytes?.takeIf { it >= 0 }?.let(MediaFormatter::fileSize),
    ).joinToString(separator = " · ")
}

private const val MAX_EXTENSION_LABEL_LENGTH = 5

private fun StickerArt.toStickerUi(): StickerUi = when (this) {
    is StickerArt.Uploaded -> StickerUi.Uploaded(image.toImageUi())
    is StickerArt.Bundled -> StickerUi.Bundled(id)
}

private fun MessagePoll.toPollUi(): PollUi = PollUi(
    question = question,
    multiple = multiple,
    options = options.map { PollOptionUi(it.id, it.text, it.votes, it.selected) }.toImmutableList(),
)
