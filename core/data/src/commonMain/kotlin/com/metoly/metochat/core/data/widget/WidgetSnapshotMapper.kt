@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.widget

import com.metoly.metochat.core.data.conversation.toDomain
import com.metoly.metochat.core.data.local.instantOfEpochMicros
import com.metoly.metochat.core.data.message.toDomain
import com.metoly.metochat.core.database.entity.ConversationEntity
import com.metoly.metochat.core.database.entity.MessageEntity
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.LastMessagePreview
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.model.widget.WidgetChat
import com.metoly.metochat.core.model.widget.WidgetContentKind
import com.metoly.metochat.core.model.widget.WidgetContract
import com.metoly.metochat.core.model.widget.WidgetMessage
import com.metoly.metochat.core.model.widget.WidgetSnapshot

/** A snapshot plus the set of avatar images it references. */
internal data class WidgetDraft(
    val snapshot: WidgetSnapshot,
    val avatarRefs: Set<WidgetAvatarRef>,
)

/**
 * Builds the whole widget payload from the offline Room cache (ADR 0049 §2). The device database is
 * the single source of truth (R-OFF-1), so a widget always shows exactly what the app last knew,
 * also offline. When [showPreviews] is `false`, no message plaintext is written to the payload —
 * only the [WidgetContentKind] labels — honouring the notification "show previews" switch.
 */
internal fun buildWidgetDraft(
    viewerId: String,
    conversations: List<ConversationEntity>,
    messages: List<MessageEntity>,
    showPreviews: Boolean,
    nowEpochMillis: Long,
): WidgetDraft {
    val refs = LinkedHashSet<WidgetAvatarRef>()
    val previews = conversations.map { it.toDomain() }
    val byId = previews.associateBy { it.id.value }

    val chats = previews
        .filterNot { it.isArchived }
        .take(WidgetContract.MAX_CHATS)
        .map { preview -> preview.toWidgetChat(showPreviews, refs) }

    val widgetMessages = messages.mapNotNull { entity ->
        val conversation = byId[entity.conversationId] ?: return@mapNotNull null
        entity.toWidgetMessage(conversation, viewerId, showPreviews, refs)
    }.take(WidgetContract.MAX_MESSAGES)

    val snapshot = WidgetSnapshot(
        signedIn = true,
        showPreviews = showPreviews,
        unreadTotal = previews.sumOf { it.unreadCount },
        chats = chats,
        messages = widgetMessages,
        updatedAtEpochMillis = nowEpochMillis,
    )
    return WidgetDraft(snapshot, refs)
}

private fun ConversationPreview.toWidgetChat(
    showPreviews: Boolean,
    refs: MutableSet<WidgetAvatarRef>,
): WidgetChat {
    val title = widgetTitle()
    val last = lastMessage
    val contentKind = last?.widgetContentKind() ?: WidgetContentKind.None
    val text = if (showPreviews) last?.text?.takeIf { it.isNotBlank() } else null
    val avatar = avatarRef()
    if (avatar != null) refs += avatar
    return WidgetChat(
        conversationId = id.value,
        title = title,
        isGroup = this.kind == ConversationKind.Group,
        unreadCount = unreadCount.coerceAtLeast(0),
        subtitle = text,
        subtitleKind = contentKind,
        avatarFileName = avatar?.fileName,
        initials = initialsOf(title),
    )
}

private fun MessageEntity.toWidgetMessage(
    conversation: ConversationPreview,
    viewerId: String,
    showPreviews: Boolean,
    refs: MutableSet<WidgetAvatarRef>,
): WidgetMessage? {
    // The DAO already excludes own messages; keep the guard here so a future query change cannot
    // make the widget show something the user wrote themselves as "incoming".
    if (senderId == viewerId) return null
    val message = toDomain()
    val body = widgetBodyOf(message.content) ?: return null
    val (rawText, contentKind) = body
    val chatTitle = conversation.widgetTitle()
    val isGroup = conversation.kind == ConversationKind.Group

    val sender = conversation.senderOf(message.senderId.value, isGroup)
    val senderName = when {
        isGroup -> displayNameOf(sender) ?: chatTitle
        else -> chatTitle
    }
    val avatar = when {
        isGroup -> sender?.avatarUrl?.let { WidgetAvatarRef.Public(it) }
            ?: conversation.groupPhotoPath?.let { WidgetAvatarRef.Private(it) }
        else -> conversation.peer?.avatarUrl?.let { WidgetAvatarRef.Public(it) }
    }
    if (avatar != null) refs += avatar

    return WidgetMessage(
        messageId = message.id.value,
        conversationId = conversation.id.value,
        chatTitle = chatTitle,
        isGroup = isGroup,
        senderName = senderName,
        senderInitials = initialsOf(senderName),
        avatarFileName = avatar?.fileName,
        text = if (showPreviews) rawText?.takeIf { it.isNotBlank() } else null,
        contentKind = contentKind,
        sentAtEpochMillis = instantOfEpochMicros(sentAtMicros).toEpochMilliseconds(),
        unreadCount = conversation.unreadCount.coerceAtLeast(0),
    )
}

/** The peer in a direct chat; in a group, the member whose id is [senderId]. */
private fun ConversationPreview.senderOf(senderId: String, isGroup: Boolean): UserProfile? =
    if (isGroup) participants.firstOrNull { it.profile.id.value == senderId }?.profile else peer

/** The avatar of a chat row: its group photo, or the peer's profile photo. */
private fun ConversationPreview.avatarRef(): WidgetAvatarRef? = when (kind) {
    ConversationKind.Group -> groupPhotoPath?.let { WidgetAvatarRef.Private(it) }
    ConversationKind.Direct -> peer?.avatarUrl?.let { WidgetAvatarRef.Public(it) }
}

private fun ConversationPreview.widgetTitle(): String = when (kind) {
    ConversationKind.Group -> title?.takeIf { it.isNotBlank() } ?: FALLBACK_GROUP
    ConversationKind.Direct -> displayNameOf(peer) ?: FALLBACK_CHAT
}

private fun displayNameOf(profile: UserProfile?): String? =
    profile?.displayName?.takeIf { it.isNotBlank() }
        ?: profile?.username?.takeIf { it.isNotBlank() }?.let { "@$it" }

/** One or two letters for the avatar placeholder; never an empty string. */
private fun initialsOf(name: String): String = name
    .trim()
    .removePrefix("@")
    .split(Regex("\\s+"))
    .filter { it.isNotEmpty() }
    .take(2)
    .map { it.first().uppercaseChar() }
    .joinToString(separator = "")
    .ifEmpty { "?" }

/** `null` means "do not show this row" (deleted, sealed, system event). */
private fun widgetBodyOf(content: MessageContent): Pair<String?, WidgetContentKind>? = when (content) {
    is MessageContent.Text -> content.body to WidgetContentKind.Text
    is MessageContent.Image -> content.caption to WidgetContentKind.Photo
    is MessageContent.MultiImage -> content.caption to WidgetContentKind.Photos
    is MessageContent.Video -> content.caption to WidgetContentKind.Video
    is MessageContent.Audio -> null to WidgetContentKind.Voice
    is MessageContent.AudioFile -> content.caption to WidgetContentKind.Audio
    is MessageContent.Document -> content.caption to WidgetContentKind.Document
    is MessageContent.Location -> content.label to WidgetContentKind.Location
    is MessageContent.Sticker -> null to WidgetContentKind.Sticker
    is MessageContent.Poll -> content.poll.question to WidgetContentKind.Poll
    is MessageContent.Unsupported -> null to WidgetContentKind.Unsupported
    is MessageContent.Encrypted -> null to WidgetContentKind.Encrypted
    // These carry no previewable content for a widget.
    is MessageContent.System, is MessageContent.Deleted -> null
}

/** Fallback category of a chat-list last message (already a `MessageKind` on the preview). */
private fun LastMessagePreview.widgetContentKind(): WidgetContentKind = when (kind) {
    MessageKind.Text -> WidgetContentKind.Text
    MessageKind.Image -> WidgetContentKind.Photo
    MessageKind.MultiImage -> WidgetContentKind.Photos
    MessageKind.Video -> WidgetContentKind.Video
    MessageKind.Audio -> WidgetContentKind.Voice
    MessageKind.AudioFile -> WidgetContentKind.Audio
    MessageKind.Document -> WidgetContentKind.Document
    MessageKind.Location -> WidgetContentKind.Location
    MessageKind.Sticker -> WidgetContentKind.Sticker
    MessageKind.Poll -> WidgetContentKind.Poll
    MessageKind.System -> WidgetContentKind.Text
    MessageKind.Encrypted -> WidgetContentKind.Encrypted
    MessageKind.Deleted, MessageKind.Unsupported -> WidgetContentKind.Unsupported
}

private const val FALLBACK_GROUP: String = "Group"
private const val FALLBACK_CHAT: String = "Chat"
