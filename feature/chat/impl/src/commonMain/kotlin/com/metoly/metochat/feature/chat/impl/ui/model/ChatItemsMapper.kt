package com.metoly.metochat.feature.chat.impl.ui.model

import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.OutgoingMessageStatus
import com.metoly.metochat.core.ui.time.MetoDateTimeFormatter
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/** Consecutive messages of one sender closer than this are drawn as one group. */
internal val MessageGroupWindow: Duration = 5.minutes

private class Entry(
    val key: String,
    val clientId: String,
    val senderKey: String,
    val text: String,
    val sentAt: Instant,
    val date: LocalDate,
    val time: String,
    val isMine: Boolean,
    val status: MessageStatusUi?,
)

/**
 * Turns a [MessageTimeline] into list rows, **newest first** (the list uses `reverseLayout`):
 * unconfirmed messages, then stored ones, with a [DaySeparatorUi] after the oldest message of
 * every day (above it on screen) and bubble grouping. Runs off the main thread in the ViewModel.
 *
 * @param peerLastReadAt the peer has seen every message sent at or before this instant.
 */
internal fun buildChatItems(
    timeline: MessageTimeline,
    peerLastReadAt: Instant?,
    timeZone: TimeZone,
    today: LocalDate,
): ImmutableList<ChatItemUi> {
    val viewer = timeline.viewerId.value
    val entries = ArrayList<Entry>(timeline.outgoing.size + timeline.messages.size)

    timeline.outgoing.forEach { message ->
        entries += entry(
            key = "$viewer:${message.clientId.value}",
            clientId = message.clientId.value,
            senderKey = viewer,
            text = message.content.displayText(),
            sentAt = message.createdAt,
            isMine = true,
            status = when (message.status) {
                OutgoingMessageStatus.Sending -> MessageStatusUi.Sending
                is OutgoingMessageStatus.Failed -> MessageStatusUi.Failed
            },
            timeZone = timeZone,
        )
    }
    timeline.messages.forEach { message ->
        val isMine = message.senderId.value == viewer
        entries += entry(
            key = "${message.senderId.value}:${message.clientId.value}",
            clientId = message.clientId.value,
            senderKey = message.senderId.value,
            text = message.content.displayText(),
            sentAt = message.sentAt,
            isMine = isMine,
            status = when {
                !isMine -> null
                peerLastReadAt != null && message.sentAt <= peerLastReadAt -> MessageStatusUi.Seen
                else -> MessageStatusUi.Sent
            },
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
            items += MessageItemUi(
                key = entry.key,
                clientId = entry.clientId,
                text = entry.text,
                time = entry.time,
                isMine = entry.isMine,
                status = entry.status,
                isFirstInGroup = older == null || !isSameGroup(older = older, newer = entry),
                isLastInGroup = newer == null || !isSameGroup(older = entry, newer = newer),
            )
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
    senderKey: String,
    text: String,
    sentAt: Instant,
    isMine: Boolean,
    status: MessageStatusUi?,
    timeZone: TimeZone,
): Entry = Entry(
    key = key,
    clientId = clientId,
    senderKey = senderKey,
    text = text,
    sentAt = sentAt,
    date = MetoDateTimeFormatter.localDate(sentAt, timeZone),
    time = MetoDateTimeFormatter.time(sentAt, timeZone),
    isMine = isMine,
    status = status,
)

private fun isSameGroup(older: Entry, newer: Entry): Boolean =
    older.senderKey == newer.senderKey &&
        older.date == newer.date &&
        (newer.sentAt - older.sentAt).absoluteValue <= MessageGroupWindow

private fun MessageContent.displayText(): String = when (this) {
    is MessageContent.Text -> body
}
