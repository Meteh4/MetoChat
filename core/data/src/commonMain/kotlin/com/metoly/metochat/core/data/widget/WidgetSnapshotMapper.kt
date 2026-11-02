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
 *
 * Archived conversations are excluded from both the chat rows and the message feed: the home screen
 * must never reveal a chat the user deliberately put away. The unread total is the sum of the
 * badges actually drawn, never of the whole database. [darkTheme] carries the device's theme
 * preference (`null` = follow the OS, ADR 0035) so the widget matches the app, not just the system.
 */
internal fun buildWidgetDraft(
    viewerId: String,
    conversations: List<ConversationEntity>,
    messages: List<MessageEntity>,
    showPreviews: Boolean,
    darkTheme: Boolean?,
    nowEpochMillis: Long,
    nativeHistories: List<MlsWidgetHistory> = emptyList(),
): WidgetDraft {
    val refs = LinkedHashSet<WidgetAvatarRef>()
    val nativeById = nativeHistories.associateBy { it.conversationId }
    val previews = conversations.map { entity ->
        val preview = entity.toDomain()
        // A protected/unknown route cannot reuse an old Room group title or avatar path,
        // including when this installation has not joined a Welcome or its vault is locked.
        if (preview.kind == ConversationKind.Group && preview.id.value in nativeById) {
            preview.copy(title = null, groupPhotoPath = null, lastMessage = null, participants = emptyList())
        } else preview
    }
    val byId = previews.associateBy { it.id.value }

    val visible = previews
        .filterNot { it.isArchived }
        .take(WidgetContract.MAX_CHATS)
    val chats = visible.map { preview ->
        preview.toWidgetChat(showPreviews, refs, nativeById[preview.id.value])
    }

    // The DAO already balances this list (at most PER_CHAT_CAP per conversation), but the mapper
    // enforces the same cap as a last line of defence: a future query change must not let one busy
    // group starve the others and make "previous message" useless (ADR 0049 §4).
    val perChat = HashMap<String, Int>()
    val widgetMessages = messages
        .sortedWith(compareByDescending<MessageEntity> { it.sentAtMicros }.thenByDescending { it.id })
        .mapNotNull { entity ->
            val conversation = byId[entity.conversationId] ?: return@mapNotNull null
            // Native MLS history, even when the vault is temporarily locked, cannot fall back
            // to a stale plaintext Room message from an older protocol in this widget.
            if (conversation.isArchived || entity.conversationId in nativeById) return@mapNotNull null
            val seen = perChat[entity.conversationId] ?: 0
            if (seen >= WidgetContract.PER_CHAT_CAP) return@mapNotNull null
            val mapped = entity.toWidgetMessage(conversation, viewerId, showPreviews, refs)
            if (mapped != null) perChat[entity.conversationId] = seen + 1
            mapped
        }
        .take(WidgetContract.MAX_MESSAGES)
    // A protected history yields ONLY generic encrypted rows and locally authenticated IDs.
    // Never serialize its decrypted body, attachment details or sender device into a widget file.
    val nativeMessages = nativeHistories.flatMap { history ->
        val conversation = byId[history.conversationId]
            ?.takeUnless { it.isArchived } ?: return@flatMap emptyList()
        history.incoming.take(WidgetContract.PER_CHAT_CAP).mapNotNull { entry ->
            entry.takeIf { it.conversationId == history.conversationId && it.senderId != viewerId }
                ?.toWidgetMessage(conversation, refs)
        }
    }
    val feed = (widgetMessages + nativeMessages)
        .sortedWith(compareByDescending<WidgetMessage> { it.sentAtEpochMillis }.thenByDescending { it.messageId })
        .take(WidgetContract.MAX_MESSAGES)

    val snapshot = WidgetSnapshot(
        signedIn = true,
        showPreviews = showPreviews,
        darkTheme = darkTheme,
        unreadTotal = visible.sumOf { it.unreadCount.coerceAtLeast(0) },
        chats = chats,
        messages = feed,
        updatedAtEpochMillis = nowEpochMillis,
    )
    return WidgetDraft(snapshot, refs)
}

private fun ConversationPreview.toWidgetChat(
    showPreviews: Boolean,
    refs: MutableSet<WidgetAvatarRef>,
    native: MlsWidgetHistory?,
): WidgetChat {
    val title = widgetTitle()
    val last = lastMessage
    val contentKind = when {
        native != null -> if (native.newest != null) WidgetContentKind.Encrypted else WidgetContentKind.None
        else -> last?.widgetContentKind() ?: WidgetContentKind.None
    }
    val text = if (showPreviews && native == null) last?.text?.takeIf { it.isNotBlank() } else null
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
    if (senderId == viewerId || isEncrypted) return null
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
        isGroup -> WidgetAvatarRef.publicOrNull(sender?.avatarUrl)
            ?: WidgetAvatarRef.privateOrNull(conversation.groupPhotoPath)
        else -> WidgetAvatarRef.publicOrNull(conversation.peer?.avatarUrl)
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

private fun MlsWidgetMessage.toWidgetMessage(
    conversation: ConversationPreview,
    refs: MutableSet<WidgetAvatarRef>,
): WidgetMessage {
    val chatTitle = conversation.widgetTitle()
    val isGroup = conversation.kind == ConversationKind.Group
    val sender = conversation.senderOf(senderId, isGroup)
    val senderName = if (isGroup) displayNameOf(sender) ?: chatTitle else chatTitle
    val avatar = if (isGroup) {
        WidgetAvatarRef.publicOrNull(sender?.avatarUrl)
            ?: WidgetAvatarRef.privateOrNull(conversation.groupPhotoPath)
    } else {
        WidgetAvatarRef.publicOrNull(conversation.peer?.avatarUrl)
    }
    if (avatar != null) refs += avatar
    return WidgetMessage(
        messageId = messageId,
        conversationId = conversationId,
        chatTitle = chatTitle,
        isGroup = isGroup,
        senderName = senderName,
        senderInitials = initialsOf(senderName),
        avatarFileName = avatar?.fileName,
        text = null,
        contentKind = WidgetContentKind.Encrypted,
        sentAtEpochMillis = sentAtEpochMillis,
        unreadCount = conversation.unreadCount.coerceAtLeast(0),
    )
}

/** The peer in a direct chat; in a group, the member whose id is [senderId]. */
private fun ConversationPreview.senderOf(senderId: String, isGroup: Boolean): UserProfile? =
    if (isGroup) participants.firstOrNull { it.profile.id.value == senderId }?.profile else peer

/** The avatar of a chat row: its group photo, or the peer's profile photo. */
private fun ConversationPreview.avatarRef(): WidgetAvatarRef? = when (kind) {
    ConversationKind.Group -> WidgetAvatarRef.privateOrNull(groupPhotoPath)
    ConversationKind.Direct -> WidgetAvatarRef.publicOrNull(peer?.avatarUrl)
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
    is MessageContent.System, is MessageContent.Reaction, is MessageContent.Edit,
    is MessageContent.Retraction, is MessageContent.PollVote, is MessageContent.Deleted -> null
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
