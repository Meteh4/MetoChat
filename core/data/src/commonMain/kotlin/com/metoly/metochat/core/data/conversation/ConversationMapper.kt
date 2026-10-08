package com.metoly.metochat.core.data.conversation

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.network.conversation.dto.ConversationPreviewDto

internal fun ConversationPreviewDto.toDomain(): ConversationPreview = ConversationPreview(
    id = ConversationId(conversationId),
    peer = UserProfile(
        id = UserId(peerId),
        username = peerUsername,
        displayName = peerDisplayName,
        avatarUrl = peerAvatarUrl,
    ),
    lastActivityAt = lastMessageAt ?: createdAt,
)
