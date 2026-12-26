@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.conversation

import com.metoly.metochat.core.data.local.instantOfEpochMicros
import com.metoly.metochat.core.data.local.toEpochMicros
import com.metoly.metochat.core.data.paging.ConversationKey
import com.metoly.metochat.core.data.paging.TimeKey
import com.metoly.metochat.core.database.entity.ConversationEntity
import com.metoly.metochat.core.model.conversation.ConversationCursor
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationParticipant
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.ConversationRole
import com.metoly.metochat.core.model.conversation.LastMessagePreview
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.network.conversation.dto.ConversationCursorDto
import kotlinx.serialization.json.Json

private val ParticipantJson = Json { ignoreUnknownKeys = true }

internal fun ConversationPreview.toEntity(): ConversationEntity = ConversationEntity(
    id = id.value,
    lastActivityMicros = lastActivityAt.toEpochMicros(),
    peerId = peer?.id?.value,
    peerUsername = peer?.username,
    peerDisplayName = peer?.displayName,
    peerAvatarUrl = peer?.avatarUrl,
    peerLastReadMicros = peerLastReadAt?.toEpochMicros(),
    unreadCount = unreadCount,
    lastMessageId = lastMessage?.id?.value,
    lastMessageSenderId = lastMessage?.senderId?.value,
    lastMessageKind = lastMessage?.kind?.name,
    lastMessageText = lastMessage?.text,
    lastMessageSentMicros = lastMessage?.sentAt?.toEpochMicros(),
    lastMessageAttachmentCount = lastMessage?.attachmentCount ?: 0,
    lastMessageFileName = lastMessage?.fileName,
    lastMessageDurationMillis = lastMessage?.durationMillis,
    // Kept although the chat list does not draw it: the stored copy must equal the row the server
    // sent, so a future reader of the cache sees the same conversation the banner decided on.
    lastMessageMentionsMe = lastMessage?.mentionsMe ?: false,
    kind = kind.value,
    title = title,
    currentUserRole = currentUserRole?.value,
    participantsJson = participants.takeIf { kind == ConversationKind.Group }?.let {
        ParticipantJson.encodeToString(it)
    },
    groupPhotoPath = groupPhotoPath,
    mutedUntilMicros = mutedUntil?.toEpochMicros(),
    pinnedAtMicros = pinnedAt?.toEpochMicros(),
    archivedAtMicros = archivedAt?.toEpochMicros(),
)

internal fun ConversationEntity.toDomain(): ConversationPreview {
    val conversationKind = ConversationKind.fromValue(this.kind)
    val peerIdValue = this.peerId
    val peerUsernameValue = this.peerUsername
    return ConversationPreview(
        id = ConversationId(id),
        peer = if (peerIdValue != null && peerUsernameValue != null) {
            UserProfile(
                id = UserId(peerIdValue),
                username = peerUsernameValue,
                displayName = peerDisplayName,
                avatarUrl = peerAvatarUrl,
            )
        } else {
            null
        },
        lastActivityAt = instantOfEpochMicros(lastActivityMicros),
        lastMessage = lastMessagePreview(),
        unreadCount = unreadCount,
        peerLastReadAt = peerLastReadMicros?.let(::instantOfEpochMicros),
        kind = conversationKind,
        title = title,
        participants = participantsJson?.let { json ->
            runCatching { ParticipantJson.decodeFromString<List<ConversationParticipant>>(json) }
                .getOrDefault(emptyList())
        }.orEmpty(),
        currentUserRole = currentUserRole?.let { ConversationRole.fromValue(it) },
        groupPhotoPath = groupPhotoPath,
        mutedUntil = mutedUntilMicros?.let(::instantOfEpochMicros),
        pinnedAt = pinnedAtMicros?.let(::instantOfEpochMicros),
        archivedAt = archivedAtMicros?.let(::instantOfEpochMicros),
    )
}

private fun ConversationEntity.lastMessagePreview(): LastMessagePreview? {
    val id = lastMessageId ?: return null
    val senderId = lastMessageSenderId ?: return null
    val sentMicros = lastMessageSentMicros ?: return null
    return LastMessagePreview(
        id = MessageId(id),
        senderId = UserId(senderId),
        kind = MessageKind.entries.firstOrNull { it.name == lastMessageKind } ?: MessageKind.Unsupported,
        text = lastMessageText.orEmpty(),
        sentAt = instantOfEpochMicros(sentMicros),
        attachmentCount = lastMessageAttachmentCount,
        fileName = lastMessageFileName,
        durationMillis = lastMessageDurationMillis,
        mentionsMe = lastMessageMentionsMe,
    )
}

internal fun ConversationEntity.timeKey(): TimeKey = TimeKey(lastActivityMicros, id)

/** The chat list's own position of a stored conversation: pinned first, then newest (ADR 0032). */
internal fun ConversationEntity.conversationKey(): ConversationKey =
    ConversationKey(pinned = pinnedAtMicros != null, micros = lastActivityMicros, id = id)

internal fun TimeKey.toConversationCursor(): ConversationCursorDto =
    ConversationCursorDto(lastActivityAt = instantOfEpochMicros(micros), id = id)

internal fun ConversationKey.toConversationCursorDto(): ConversationCursorDto =
    ConversationCursorDto(lastActivityAt = instantOfEpochMicros(micros), id = id, pinned = pinned)

internal fun ConversationCursor.toCursorDto(): ConversationCursorDto =
    ConversationCursorDto(lastActivityAt = lastActivityAt, id = id.value, pinned = isPinned)
