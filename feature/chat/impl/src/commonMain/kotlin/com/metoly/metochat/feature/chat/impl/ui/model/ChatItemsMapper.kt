@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.model

import com.metoly.metochat.core.model.conversation.ConversationParticipant
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.OutgoingMessage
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
    val groupReceipt: GroupReceiptUi?,
    val isRecoveredArchive: Boolean,
)

/** A disputed outbox attempt and the stored row with its client id need distinct UI keys. */
internal fun MessageTimeline.outgoingItemKey(message: OutgoingMessage): String {
    val key = "${viewerId.value}:${message.clientId.value}"
    val disputed = (message.status as? OutgoingMessageStatus.Failed)?.error == MessageError.ConfirmationUnknown
    return if (disputed && messages.any { it.senderId == viewerId && it.clientId == message.clientId }) {
        "outbox:$key"
    } else {
        key
    }
}

/**
 * Turns a [MessageTimeline] into list rows, with the **newest first** (the list uses `reverseLayout`):
 * unconfirmed messages, then stored ones, with a [DaySeparatorUi] after the oldest message of
 * every day (above it on screen) and bubble grouping. Runs off the main thread in the ViewModel.
 *
 * @param peerLastReadAt the direct peer—or, in a group, every other member—has read messages sent
 *   at or before this instant.
 * @param mentionNames how each member is written after `@` (ADR 0040), so a bubble can highlight
 *   the names a message actually calls.
 * @param groupMembers the participants of a group, with their own read cursors (ADR 0046); empty
 *   for a direct chat. Each stored message the signed-in user sent gets the members who have read
 *   it and those who have not.
 * @param peerMlsReadDeliveryOrder the current direct peer's committed relay-order read cursor.
 * @param peerMlsJoinDeliveryOrder the last delivery before that peer joined. Missing metadata
 *   cannot make a native message Seen via the legacy timestamp fallback.
 */
internal fun buildChatItems(
    timeline: MessageTimeline,
    peerLastReadAt: Instant?,
    timeZone: TimeZone,
    today: LocalDate,
    senderNames: Map<String, String> = emptyMap(),
    mentionNames: Map<String, String> = emptyMap(),
    groupMembers: List<ConversationParticipant> = emptyList(),
    peerMlsReadDeliveryOrder: Long? = null,
    peerMlsJoinDeliveryOrder: Long? = null,
): ImmutableList<ChatItemUi> {
    val viewer = timeline.viewerId.value
    val entries = ArrayList<Entry>(timeline.outgoing.size + timeline.messages.size)
    // Everyone a group message can be read by: the other members, the viewer excluded.
    val readers = groupMembers.filter { it.profile.id != timeline.viewerId }

    timeline.outgoing.forEach { message ->
        entries += entry(
            key = timeline.outgoingItemKey(message),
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
            groupReceipt = null,
        )
    }
    timeline.messages.forEach { message ->
        val isMine = message.senderId.value == viewer
        val receipt = if (isMine && !message.isDeleted && !message.isRecoveredArchive) {
            if (message.isNativeMls) message.mlsDeliveryOrder?.let { groupReceiptForMls(it, readers) }
            else groupReceiptFor(message.sentAt, readers)
        } else null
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
                message.isRecoveredArchive -> MessageStatusUi.Sent
                // A group: seen once every member who was in it has read it (ADR 0046).
                receipt != null -> when {
                    receipt.seen.isNotEmpty() && receipt.notSeen.isEmpty() -> MessageStatusUi.Seen
                    else -> MessageStatusUi.Sent
                }
                // A direct MLS read needs the exact native order and the current peer's own
                // read/join boundaries. A pre-v13 sender ACK never uses legacy timestamps.
                message.isNativeMls -> if (directMlsReadThrough(message.mlsDeliveryOrder,
                        peerMlsReadDeliveryOrder, peerMlsJoinDeliveryOrder)) MessageStatusUi.Seen
                    else MessageStatusUi.Sent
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
            groupReceipt = receipt,
            isRecoveredArchive = message.isRecoveredArchive,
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
                    photoWasSet = systemEvent.photoWasSet,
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
                    groupReceipt = entry.groupReceipt,
                    isRecoveredArchive = entry.isRecoveredArchive,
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
    groupReceipt: GroupReceiptUi?,
    isRecoveredArchive: Boolean = false,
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
    groupReceipt = groupReceipt,
    isRecoveredArchive = isRecoveredArchive,
)

/**
 * Splits the other members of a group into those whose read cursor reaches [sentAt] (they have
 * read the message) and those who have not. A member who has never opened the chat has no cursor
 * and is in the second group, unless they joined after [sentAt]: a message sent before they were
 * added is not theirs to read. `null` when there is nobody else to read the message.
 */
private fun groupReceiptFor(sentAt: Instant, readers: List<ConversationParticipant>): GroupReceiptUi? {
    if (readers.isEmpty()) return null
    val seen = readers.filter { it.hasReadThrough(sentAt) }
    val notSeen = readers.filter { !it.hasReadThrough(sentAt) && it.wasMemberAt(sentAt) }
    return GroupReceiptUi(
        // The most recent reader first: the last to have read is the one the user is most likely asking about.
        seen = seen
            .sortedWith(compareByDescending<ConversationParticipant> { it.lastReadAt })
            .map { it.toGroupReaderUi() }
            .toImmutableList(),
        notSeen = notSeen.map { it.toGroupReaderUi() }.toImmutableList(),
    )
}

/** Only an exact native order and a COMPLETE current member cursor snapshot can produce a
 * positive MLS receipt. Both joins and reads are ordered by relay commit, not by wall clock. */
private fun groupReceiptForMls(order: Long, readers: List<ConversationParticipant>): GroupReceiptUi? {
    if (order <= 0 || readers.isEmpty() || readers.any {
        (it.mlsJoinDeliveryOrder ?: -1L) < 0L || (it.mlsReadDeliveryOrder ?: -1L) < 0L
    }) return null
    val present = readers.filter { it.mlsJoinDeliveryOrder!! < order }
    val seen = present.filter { it.mlsReadDeliveryOrder!! >= order }
    val notSeen = present.filter { it.mlsReadDeliveryOrder!! < order }
    return GroupReceiptUi(
        seen = seen.sortedWith(compareByDescending<ConversationParticipant> { it.mlsReadDeliveryOrder })
            .map { it.toGroupReaderUi() }.toImmutableList(),
        notSeen = notSeen.map { it.toGroupReaderUi() }.toImmutableList(),
    )
}

/** Relay receipt metadata cannot prove identity, but a current peer's committed cursor can
 * show Seen only for an exact native send after that peer joined. */
private fun directMlsReadThrough(order: Long?, read: Long?, joined: Long?): Boolean =
    order != null && order > 0L && joined != null && joined >= 0L && joined < order &&
        read != null && read >= order

/** The member's read cursor reaches [sentAt]: they have read that message. */
private fun ConversationParticipant.hasReadThrough(sentAt: Instant): Boolean =
    lastReadAt?.let { sentAt <= it } == true

/** The member had joined by [sentAt]. A server that does not say counts them as a member. */
private fun ConversationParticipant.wasMemberAt(sentAt: Instant): Boolean =
    joinedAt?.let { it <= sentAt } ?: true

private fun isSameGroup(older: Entry, newer: Entry): Boolean =
    older.body !is MessageBodyUi.System && newer.body !is MessageBodyUi.System &&
        older.senderKey == newer.senderKey &&
        older.date == newer.date &&
        (newer.sentAt - older.sentAt).absoluteValue <= MessageGroupWindow

