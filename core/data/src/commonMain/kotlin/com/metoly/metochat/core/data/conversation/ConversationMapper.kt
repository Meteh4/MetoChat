@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.conversation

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
import com.metoly.metochat.core.network.conversation.dto.ConversationPreviewDto
import com.metoly.metochat.core.network.message.dto.MessageKindDto

internal fun ConversationPreviewDto.toDomain(): ConversationPreview {
    val kind = ConversationKind.fromValue(conversationKind)
    val peerIdValue = this.peerId
    val peerUsernameValue = this.peerUsername
    val peer = if (peerIdValue != null && peerUsernameValue != null) {
        UserProfile(
            id = UserId(peerIdValue),
            username = peerUsernameValue,
            displayName = peerDisplayName,
            avatarUrl = peerAvatarUrl,
        )
    } else {
        null
    }
    return ConversationPreview(
        id = ConversationId(conversationId),
        peer = peer,
        lastActivityAt = lastMessageAt ?: createdAt,
        lastMessage = lastMessagePreview(),
        unreadCount = unreadCount.coerceAtLeast(0),
        peerLastReadAt = peerLastReadAt,
        peerMlsReadDeliveryOrder = peerMlsReadDeliveryOrder,
        peerMlsJoinDeliveryOrder = peerMlsJoinDeliveryOrder,
        kind = kind,
        title = conversationTitle,
        participants = participants.map { participant ->
            ConversationParticipant(
                profile = UserProfile(
                    id = UserId(participant.userId),
                    username = participant.username,
                    displayName = participant.displayName,
                    avatarUrl = participant.avatarUrl,
                ),
                role = ConversationRole.fromValue(participant.role),
                lastReadAt = participant.lastReadAt,
                joinedAt = participant.joinedAt,
                mlsReadDeliveryOrder = participant.mlsReadDeliveryOrder,
                mlsJoinDeliveryOrder = participant.mlsJoinDeliveryOrder,
            )
        },
        currentUserRole = currentUserRole?.let { ConversationRole.fromValue(it) },
        groupPhotoPath = groupPhotoPath,
        mutedUntil = mutedUntil,
        pinnedAt = pinnedAt,
        archivedAt = archivedAt,
    )
}

private fun ConversationPreviewDto.lastMessagePreview(): LastMessagePreview? {
    val id = lastMessageId ?: return null
    val senderId = lastMessageSenderId ?: return null
    val sentAt = lastMessageCreatedAt ?: return null
    return LastMessagePreview(
        id = MessageId(id),
        senderId = UserId(senderId),
        kind = if (lastMessageDeleted) MessageKind.Deleted else messageKindOf(lastMessageKind),
        // A server cannot make an encrypted preview show an untrusted plaintext body, even if
        // ciphertext/nonce is missing or it supplies both fields at once.
        text = if (lastMessageDeleted || lastMessageKind == MessageKindDto.SYSTEM || lastMessageIsEncrypted) ""
            else lastMessageBody.orEmpty(),
        sentAt = sentAt,
        attachmentCount = (lastMessageAttachmentCount ?: 0).coerceAtLeast(0),
        fileName = lastMessageFileName,
        durationMillis = lastMessageDurationMs,
        mentionsMe = lastMessageMentionsMe,
        // A sealed row has no body on the server: the ciphertext is opened on this device
        // (ADR 0048 §2.10). A row without its nonce cannot be opened, so it is reported as
        // plaintext-empty, which the list draws as "encrypted message".
        sealed = sealedPreview(),
    )
}

/** The sealed form of this row, or `null` when the newest message is plaintext. */
private fun ConversationPreviewDto.sealedPreview(): SealedPreview? {
    if (!lastMessageIsEncrypted) return null
    val ciphertext = lastMessageCiphertext ?: return null
    val nonce = lastMessageNonce ?: return null
    return SealedPreview(
        ciphertext = ciphertext,
        nonce = nonce,
        senderKeyId = lastMessageSenderKeyId.orEmpty(),
        clientId = lastMessageClientId,
        signature = lastMessageSignature,
        groupEpoch = lastMessageGroupEpoch?.toLong(),
    )
}

/** A `public.message_kind` value; `null` (servers before media messages) means text. */
internal fun messageKindOf(value: String?): MessageKind = when (value) {
    null, MessageKindDto.TEXT -> MessageKind.Text
    MessageKindDto.IMAGE -> MessageKind.Image
    MessageKindDto.MULTI_IMAGE -> MessageKind.MultiImage
    MessageKindDto.VIDEO -> MessageKind.Video
    MessageKindDto.AUDIO -> MessageKind.Audio
    MessageKindDto.AUDIO_FILE -> MessageKind.AudioFile
    MessageKindDto.DOCUMENT -> MessageKind.Document
    MessageKindDto.LOCATION -> MessageKind.Location
    MessageKindDto.STICKER -> MessageKind.Sticker
    MessageKindDto.POLL -> MessageKind.Poll
    MessageKindDto.SYSTEM -> MessageKind.System
    else -> MessageKind.Unsupported
}
