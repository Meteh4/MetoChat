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
import com.metoly.metochat.core.model.conversation.SealedPreview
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
    peerMlsReadDeliveryOrder = peerMlsReadDeliveryOrder,
    peerMlsJoinDeliveryOrder = peerMlsJoinDeliveryOrder,
    unreadCount = unreadCount,
    lastMessageId = lastMessage?.id?.value,
    lastMessageSenderId = lastMessage?.senderId?.value,
    lastMessageKind = lastMessage?.kind?.name,
    lastMessageText = lastMessage?.text,
    // A sealed newest message is cached as ciphertext; its plaintext never reaches this table.
    lastMessageCiphertext = lastMessage?.sealed?.ciphertext,
    lastMessageNonce = lastMessage?.sealed?.nonce,
    lastMessageSenderKeyId = lastMessage?.sealed?.senderKeyId,
    lastMessageClientId = lastMessage?.sealed?.clientId,
    lastMessageSignature = lastMessage?.sealed?.signature,
    lastMessageGroupEpoch = lastMessage?.sealed?.groupEpoch,
    lastMessageIsEncrypted = lastMessage?.sealed != null,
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
        peerMlsReadDeliveryOrder = peerMlsReadDeliveryOrder,
        peerMlsJoinDeliveryOrder = peerMlsJoinDeliveryOrder,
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
        // Old/corrupt rows with an encrypted flag may still have a body column. The widget and
        // chat list must never fall back to displaying it if ciphertext cannot be opened.
        text = if (lastMessageIsEncrypted) "" else lastMessageText.orEmpty(),
        sentAt = instantOfEpochMicros(sentMicros),
        attachmentCount = lastMessageAttachmentCount,
        fileName = lastMessageFileName,
        durationMillis = lastMessageDurationMillis,
        mentionsMe = lastMessageMentionsMe,
        // The plaintext columns above belong to a plaintext row; a sealed one carries its
        // ciphertext instead and is opened by `SealedPreviewOpener` (ADR 0048 §2.10).
        sealed = if (lastMessageIsEncrypted) {
            val ciphertext = lastMessageCiphertext
            val nonce = lastMessageNonce
            if (ciphertext != null && nonce != null) {
                SealedPreview(
                    ciphertext = ciphertext,
                    nonce = nonce,
                    senderKeyId = lastMessageSenderKeyId.orEmpty(),
                    clientId = lastMessageClientId,
                    signature = lastMessageSignature,
                    groupEpoch = lastMessageGroupEpoch,
                )
            } else {
                null
            }
        } else {
            null
        },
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
