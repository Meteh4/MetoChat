@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.conversations.impl.ui.model

import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.LastMessagePreview
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.core.ui.time.MetoDateTimeFormatter
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/** Unread counts above this are shown as "99+". */
private const val MAX_UNREAD_BADGE = 99

internal fun ConversationPreview.toItemUi(
    onlineUserIds: Set<UserId>,
    timeZone: TimeZone,
    today: LocalDate,
    now: Instant,
): ConversationItemUi {
    val message = lastMessage
    val peerProfile = peer
    return ConversationItemUi(
        id = id.value,
        peerId = peerProfile?.id?.value,
        nickname = peerProfile?.let { "@${it.username}" } ?: title.orEmpty(),
        fullName = peerProfile?.displayName,
        avatarUrl = peerProfile?.avatarUrl,
        isOnline = peerProfile?.id?.let { it in onlineUserIds } ?: false,
        lastMessage = message?.toLastMessageUi(),
        isLastMessageMine = message != null && peerProfile != null && message.senderId != peerProfile.id,
        timestamp = MetoDateTimeFormatter.listTimestamp(message?.sentAt ?: lastActivityAt, timeZone, today),
        unreadBadge = when {
            unreadCount <= 0 -> null
            unreadCount > MAX_UNREAD_BADGE -> "$MAX_UNREAD_BADGE+"
            else -> unreadCount.toString()
        },
        isMuted = mutedUntil != null && mutedUntil?.let { it > now } ?: false,
        isPinned = this.isPinned,
        isArchived = this.isArchived,
    )
}

internal fun LastMessagePreview.toLastMessageUi(): LastMessageUi {
    val shownKind = kind
    return LastMessageUi(
        kind = shownKind,
        // Single line in the list: line breaks would be cut off. Sticker ids and system-event JSON
        // are not user-facing text, so those kinds use their labels instead.
        text = if (showingLabel(shownKind)) {
            ""
        } else {
            text.replace(LINE_BREAKS, " ").trim()
        },
        attachmentCount = attachmentCount,
        detail = detailOf(shownKind),
    )
}

/** Kinds whose preview is a label (their text is an id, a JSON event, or nothing to show). */
private fun showingLabel(kind: MessageKind): Boolean = when (kind) {
    MessageKind.Sticker, MessageKind.Poll, MessageKind.System -> true
    MessageKind.Text, MessageKind.Image, MessageKind.MultiImage, MessageKind.Video, MessageKind.Audio,
    MessageKind.AudioFile, MessageKind.Document, MessageKind.Location, MessageKind.Unsupported,
    MessageKind.Deleted,
    -> false
}

private fun LastMessagePreview.detailOf(kind: MessageKind): String? = when (kind) {
    MessageKind.Document, MessageKind.AudioFile -> fileName
    MessageKind.Audio, MessageKind.Video -> durationMillis?.let(MediaFormatter::duration)
    MessageKind.Text, MessageKind.Image, MessageKind.MultiImage, MessageKind.Location, MessageKind.Unsupported,
    MessageKind.Deleted, MessageKind.Sticker, MessageKind.Poll, MessageKind.System,
    -> null
}

private val LINE_BREAKS = Regex("\\s*[\\r\\n]+\\s*")
