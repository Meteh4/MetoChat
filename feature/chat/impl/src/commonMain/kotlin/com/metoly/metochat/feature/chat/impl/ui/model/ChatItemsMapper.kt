@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.model

import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.OutgoingMessageStatus
import com.metoly.metochat.core.model.message.isDeleted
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
 * Turns a [MessageTimeline] into list rows, with the **newest first** (the list uses `reverseLayout`):
 * unconfirmed messages, then stored ones, with a [DaySeparatorUi] after the oldest message of
 * every day (above it on screen) and bubble grouping. Runs off the main thread in the ViewModel.
 *
 * @param peerLastReadAt the direct peer—or, in a group, every other member—has read messages sent
 *   at or before this instant.
 * @param mentionNames how each member is written after `@` (ADR 0040), so a bubble can highlight
 *   the names a message actually calls.
 */
internal fun buildChatItems(
    timeline: MessageTimeline,
    peerLastReadAt: Instant?,
    timeZone: TimeZone,
    today: LocalDate,
    senderNames: Map<String, String> = emptyMap(),
    mentionNames: Map<String, String> = emptyMap(),
): ImmutableList<ChatItemUi> {
    val viewer = timeline.viewerId.value
    val entries = ArrayList<Entry>(timeline.outgoing.size + timeline.messages.size)

    timeline.outgoing.forEach { message ->
        entries += entry(
            key = "$viewer:${message.clientId.value}",
            clientId = message.clientId.value,
            messageId = null,
            senderKey = viewer,
            body = message.content.toBodyUi(
                sentAt = message.createdAt,
                timeZone = timeZone,
                mentions = message.mentions,
                mentionNames = mentionNames,
                viewerId = timeline.viewerId,
                linkPreview = message.linkPreview,
            ),
            sentAt = message.createdAt,
            isMine = true,
            status = when (message.status) {
                OutgoingMessageStatus.Sending, is OutgoingMessageStatus.Preparing, is OutgoingMessageStatus.Uploading ->
                    MessageStatusUi.Sending
                is OutgoingMessageStatus.Failed -> MessageStatusUi.Failed
            },
            uploadProgress = when (val status = message.status) {
                is OutgoingMessageStatus.Preparing -> status.progress
                is OutgoingMessageStatus.Uploading -> status.progress
                else -> null
            },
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
            body = message.content.toBodyUi(
                sentAt = message.sentAt,
                timeZone = timeZone,
                mentions = message.mentions,
                mentionNames = mentionNames,
                viewerId = timeline.viewerId,
                linkPreview = if (message.isDeleted) null else message.linkPreview,
            ),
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

