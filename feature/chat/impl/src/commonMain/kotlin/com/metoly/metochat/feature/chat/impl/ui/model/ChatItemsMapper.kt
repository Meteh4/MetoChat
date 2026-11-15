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
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toPersistentList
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
)

/** A disputed outbox attempt and the stored row with its client id need distinct UI keys. */
internal fun MessageTimeline.outgoingItemKey(message: OutgoingMessage): String =
    outgoingItemKey(message, ownStoredClientIds())

/**
 * Reuses the mapped timeline when only an in-flight preparation/upload fraction changed. The
 * stored window and every other outgoing field must be the same; only active progress phases are
 * eligible, so status transitions and content rewrites take the full mapper path. [outgoingItemIndices]
 * comes from the identity cache's latest full pass, letting this hot path visit changed uploads
 * rather than scanning the entire loaded message window.
 */
internal fun updateOutgoingProgressRows(
    previousTimeline: MessageTimeline,
    nextTimeline: MessageTimeline,
    items: ImmutableList<ChatItemUi>,
    outgoingItemIndices: Map<String, Int>,
): ImmutableList<ChatItemUi>? {
    if (previousTimeline.viewerId != nextTimeline.viewerId ||
        previousTimeline.messages !== nextTimeline.messages ||
        previousTimeline.hasOlderMessages != nextTimeline.hasOlderMessages ||
        previousTimeline.isLoaded != nextTimeline.isLoaded ||
        previousTimeline.outgoing.size != nextTimeline.outgoing.size
    ) return null

    val changes = HashMap<String, UploadProgressChange>(previousTimeline.outgoing.size)
    for (index in previousTimeline.outgoing.indices) {
        val previous = previousTimeline.outgoing[index]
        val next = nextTimeline.outgoing[index]
        if (previous === next) continue
        if (previous.clientId != next.clientId ||
            previous.conversationId != next.conversationId ||
            previous.content !== next.content ||
            previous.createdAt != next.createdAt ||
            previous.replyTo !== next.replyTo ||
            previous.mentions !== next.mentions ||
            previous.linkPreview !== next.linkPreview
        ) return null
        val oldProgress = previous.status.activeProgressWith(next.status) ?: return null
        val newProgress = next.status.activeProgressWith(previous.status) ?: return null
        if (oldProgress != newProgress) {
            if (changes.put(previous.clientId.value, UploadProgressChange(oldProgress, newProgress)) != null) {
                return null
            }
        }
    }
    if (changes.isEmpty()) return null

    var updated: PersistentList<ChatItemUi> = items.toPersistentList()
    for ((clientId, change) in changes) {
        val index = outgoingItemIndices[clientId] ?: return null
        val row = items.getOrNull(index) as? MessageItemUi ?: return null
        if (row.clientId != clientId || row.messageId != null ||
            row.status != MessageStatusUi.Sending || row.uploadProgress != change.previous
        ) return null
        updated = updated.set(index, row.copy(uploadProgress = change.next))
    }
    return updated
}

private fun OutgoingMessageStatus.activeProgressWith(other: OutgoingMessageStatus): Float? = when {
    this is OutgoingMessageStatus.Preparing && other is OutgoingMessageStatus.Preparing -> progress
    this is OutgoingMessageStatus.Uploading && other is OutgoingMessageStatus.Uploading -> progress
    else -> null
}

private data class UploadProgressChange(val previous: Float, val next: Float)

/**
 * Preserves unchanged row identities across full mapper passes. The cache is confined to the
 * ViewModel's single mapping flow; generation-tagged entries let it update in place and discard
 * rows that left the current paging window without allocating a second N-entry key map.
 */
internal class ChatItemIdentityCache(
    initialItems: ImmutableList<ChatItemUi>? = null,
    initialIndexRevision: Long = 0L,
    initialBurstRevision: Long = 0L,
) {
    private data class CachedRow(var generation: Long, var item: ChatItemUi)

    private val rows = HashMap<String, CachedRow>(initialItems?.size ?: 16)
    private val outgoingIndices = HashMap<String, Int>()
    private var generation = 0L
    private var items = initialItems
    private var indexRevision = initialIndexRevision
    private var burstRevision = initialBurstRevision

    fun itemIndexRevision(): Long = indexRevision

    /** Changes only when the facts consumed by the deletion-burst layer change. */
    fun burstRevision(): Long = burstRevision

    init {
        initialItems?.forEachIndexed { index, item ->
            rows[item.key] = CachedRow(generation, item)
            if (item is MessageItemUi && item.messageId == null) outgoingIndices[item.clientId] = index
        }
    }

    /** Current indices of local outgoing rows; rebuilt alongside row identity on full mapping passes. */
    fun outgoingItemIndices(): Map<String, Int> = outgoingIndices

    /** Reuses equal rows by stable key, including rows that shifted after a prepend or deletion. */
    fun reuse(next: ArrayList<ChatItemUi>): ImmutableList<ChatItemUi> {
        val nextGeneration = generation + 1
        val previousItems = items
        val nextOutgoingIndices = HashMap<String, Int>(outgoingIndices.size)
        var unchanged = previousItems?.size == next.size
        var indexFactsChanged = previousItems?.size != next.size
        var burstFactsChanged = previousItems?.size != next.size
        for (index in next.indices) {
            val candidate = next[index]
            val cached = rows[candidate.key]
            val row = cached
                ?.takeIf { it.generation == generation && it.item == candidate }
                ?.item ?: candidate
            next[index] = row
            if (row is MessageItemUi && row.messageId == null) nextOutgoingIndices[row.clientId] = index
            val previousRow = previousItems?.getOrNull(index)
            if (previousRow !== row) {
                unchanged = false
                if (previousRow == null || !sameChatItemIndexFacts(row, previousRow)) indexFactsChanged = true
                if (previousRow == null || !sameChatItemBurstFacts(row, previousRow)) burstFactsChanged = true
            }
            if (cached == null) {
                rows[candidate.key] = CachedRow(nextGeneration, row)
            } else {
                cached.item = row
                cached.generation = nextGeneration
            }
        }
        val iterator = rows.entries.iterator()
        while (iterator.hasNext()) {
            if (iterator.next().value.generation != nextGeneration) iterator.remove()
        }
        generation = nextGeneration
        if (indexFactsChanged) indexRevision++
        if (burstFactsChanged) burstRevision++
        outgoingIndices.clear()
        outgoingIndices.putAll(nextOutgoingIndices)
        val result = if (unchanged) previousItems!! else next.toImmutableList()
        items = result
        return result
    }
}

/** The deletion-burst layer's five message facts, excluding content-only presentation changes. */
internal fun sameChatItemBurstFacts(item: ChatItemUi, previous: ChatItemUi): Boolean {
    if (item !is MessageItemUi || previous !is MessageItemUi) {
        return item !is MessageItemUi && previous !is MessageItemUi
    }
    return item.key == previous.key &&
        ((item.body !is MessageBodyUi.Sticker && item.body !is MessageBodyUi.Deleted) ==
            (previous.body !is MessageBodyUi.Sticker && previous.body !is MessageBodyUi.Deleted)) &&
        item.isMine == previous.isMine &&
        (item.body is MessageBodyUi.Deleted) == (previous.body is MessageBodyUi.Deleted) &&
        (item.status == MessageStatusUi.Sending) == (previous.status == MessageStatusUi.Sending)
}

/** Indexes depend only on stable key, row kind, and the server-assigned message id. */
internal fun sameChatItemIndexFacts(item: ChatItemUi, previous: ChatItemUi): Boolean =
    item.key == previous.key &&
        (item is MessageItemUi) == (previous is MessageItemUi) &&
        (item as? MessageItemUi)?.messageId == (previous as? MessageItemUi)?.messageId

/**
 * Stored client ids of the viewer, indexed once per timeline. The per-outbox `messages.any { }`
 * used to scan the whole loaded history for every disputed send on every render (F07/F09).
 */
private fun MessageTimeline.ownStoredClientIds(): Set<String> =
    messages.mapNotNullTo(HashSet<String>()) { stored ->
        stored.clientId.value.takeIf { stored.senderId == viewerId }
    }

private fun MessageTimeline.outgoingItemKey(
    message: OutgoingMessage,
    ownStoredClientIds: Set<String>,
): String {
    val key = "${viewerId.value}:${message.clientId.value}"
    val disputed = when (val error = (message.status as? OutgoingMessageStatus.Failed)?.error) {
        MessageError.ConfirmationUnknown, MessageError.DeliveryUnknown -> true
        else -> false
    }
    return if (disputed && message.clientId.value in ownStoredClientIds) "outbox:$key" else key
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
 * @param rowIdentityCache reuses value-equal rows from the previous frame by stable key.
 */
internal fun buildChatItems(
    timeline: MessageTimeline,
    peerLastReadAt: Instant?,
    timeZone: TimeZone,
    today: LocalDate,
    senderNames: Map<String, String> = emptyMap(),
    mentionNames: Map<String, String> = emptyMap(),
    groupMembers: List<ConversationParticipant> = emptyList(),
    rowIdentityCache: ChatItemIdentityCache? = null,
): ImmutableList<ChatItemUi> {
    val viewer = timeline.viewerId.value
    val entries = ArrayList<Entry>(timeline.outgoing.size + timeline.messages.size)
    // Everyone a group message can be read by: the other members, the viewer excluded. Built
    // once per timeline so each own row costs one pass over the readers, not a fresh sort (F07).
    val readers = GroupReaders(groupMembers.filter { it.profile.id != timeline.viewerId })
    // Only a disputed attempt needs to know whether a stored row already owns its client id.
    // Most renders have none, so the O(N) index is built on demand, not on every timeline.
    val ownStoredClientIds = if (timeline.outgoing.any {
            when ((it.status as? OutgoingMessageStatus.Failed)?.error) {
                MessageError.ConfirmationUnknown, MessageError.DeliveryUnknown -> true
                else -> false
            }
        }) {
        timeline.ownStoredClientIds()
    } else {
        emptySet<String>()
    }

    timeline.outgoing.forEach { message ->
        entries += entry(
            key = timeline.outgoingItemKey(message, ownStoredClientIds),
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
        val receipt = if (isMine && !message.isDeleted) readers.receipt(message.sentAt) else null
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
                // A group: seen once every member account who was in it has read it (ADR 0046). The
                // double check is an account statement, never a claim about each device of a member.
                receipt != null -> when {
                    receipt.seen.isNotEmpty() && receipt.notSeen.isEmpty() -> MessageStatusUi.Seen
                    else -> MessageStatusUi.Sent
                }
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
        )
    }

    val items = ArrayList<ChatItemUi>(entries.size + entries.size / 4)
    // Keys must be unique in a LazyColumn; guard against clock skew and malformed data. Presized
    // for the row keys plus the day separators (and the default load factor) so a long timeline
    // does not rehash every string several times while it grows from 16 buckets (F07/F09).
    val usedKeys = HashSet<String>(entries.size + entries.size / 2 + 16)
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
                    groupReceipt = entry.groupReceipt,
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
    return rowIdentityCache?.reuse(items) ?: items.toImmutableList()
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
)

/**
 * The other members of a group, indexed once per timeline. For a message's sent-at instant,
 * `receipt` splits them into those whose read cursor reaches it and those who have not. A member
 * who has never opened the chat has no cursor and is in the second group, unless they joined
 * after the message: a message sent before they were added is not theirs to read. `null` when
 * there is nobody else to read the message.
 */
private class GroupReaders(private val inMembershipOrder: List<ConversationParticipant>) {
    /**
     * One stable sort per timeline instead of one `sortedWith` for every own message. Ties keep
     * their membership order, exactly as the old per-row sort did, so the seen-by sheet's
     * "the most recent reader first" ordering is unchanged.
     */
    private val mostRecentFirst = inMembershipOrder.sortedWith(
        compareByDescending<ConversationParticipant> { it.lastReadAt }
    )

    fun receipt(sentAt: Instant): GroupReceiptUi? {
        if (inMembershipOrder.isEmpty()) return null
        // A group can have hundreds of own messages, and this ran for each of them. filter {}.map {}
        // allocated two throw-away ArrayLists per field (and grew them from the default capacity)
        // before the immutable copy. Presized builders keep the exact same ordering — most recent
        // reader first for seen, membership order for notSeen — with no intermediate list (F07).
        val seen = ArrayList<GroupReaderUi>(mostRecentFirst.size)
        // The most recent reader first: the last to have read is the one most likely asked about.
        for (member in mostRecentFirst) {
            if (member.hasReadThrough(sentAt)) seen.add(member.toGroupReaderUi())
        }
        val notSeen = ArrayList<GroupReaderUi>(inMembershipOrder.size)
        for (member in inMembershipOrder) {
            if (!member.hasReadThrough(sentAt) && member.wasMemberAt(sentAt)) {
                notSeen.add(member.toGroupReaderUi())
            }
        }
        return GroupReceiptUi(seen = seen.toImmutableList(), notSeen = notSeen.toImmutableList())
    }
}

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

