package com.metoly.metochat.feature.conversations.impl.ui.model

import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.LastMessagePreview
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.core.ui.time.MetoDateTimeFormatter
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/** Unread counts above this are shown as "99+". */
private const val MAX_UNREAD_BADGE = 99

internal fun ConversationPreview.toItemUi(
    onlineUserIds: Set<UserId>,
    timeZone: TimeZone,
    today: LocalDate,
): ConversationItemUi {
    val message = lastMessage
    return ConversationItemUi(
        id = id.value,
        nickname = "@${peer.username}",
        fullName = peer.displayName,
        avatarUrl = peer.avatarUrl,
        isOnline = peer.id in onlineUserIds,
        lastMessage = message?.toLastMessageUi(),
        isLastMessageMine = message != null && message.senderId != peer.id,
        timestamp = MetoDateTimeFormatter.listTimestamp(message?.sentAt ?: lastActivityAt, timeZone, today),
        unreadBadge = when {
            unreadCount <= 0 -> null
            unreadCount > MAX_UNREAD_BADGE -> "$MAX_UNREAD_BADGE+"
            else -> unreadCount.toString()
        },
    )
}

internal fun LastMessagePreview.toLastMessageUi(): LastMessageUi = LastMessageUi(
    kind = kind,
    // Single line in the list: line breaks of the message would only be cut off. A sticker's body is
    // its bundled id, never text to show: its label is used instead.
    text = if (kind == MessageKind.Sticker || kind == MessageKind.Poll) "" else text.replace(LINE_BREAKS, " ").trim(),
    attachmentCount = attachmentCount,
    detail = when (kind) {
        MessageKind.Document, MessageKind.AudioFile -> fileName
        MessageKind.Audio, MessageKind.Video -> durationMillis?.let(MediaFormatter::duration)
        MessageKind.Text, MessageKind.Image, MessageKind.MultiImage, MessageKind.Location, MessageKind.Unsupported,
        MessageKind.Deleted, MessageKind.Sticker, MessageKind.Poll,
        -> null
    },
)

private val LINE_BREAKS = Regex("\\s*[\\r\\n]+\\s*")
