package com.metoly.metochat.feature.conversations.impl.ui.model

import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.user.UserId

internal fun ConversationPreview.toItemUi(onlineUserIds: Set<UserId>): ConversationItemUi =
    ConversationItemUi(
        id = id.value,
        nickname = "@${peer.username}",
        fullName = peer.displayName,
        avatarUrl = peer.avatarUrl,
        isOnline = peer.id in onlineUserIds,
    )
