@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.groups.impl.ui

import com.metoly.metochat.core.model.conversation.ConversationParticipant
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.user.UserProfile

internal fun ConversationPreview.toGroupRowUi(): GroupRowUi = GroupRowUi(
    id = id.value,
    title = title.orEmpty(),
    memberCount = participants.size,
    unreadCount = unreadCount,
    photoPath = groupPhotoPath,
)

internal fun UserProfile.toGroupFriendUi(): GroupFriendUi = GroupFriendUi(
    id = id.value,
    title = displayName?.takeIf(String::isNotBlank) ?: "@$username",
    handle = "@$username",
    avatarUrl = avatarUrl,
)

internal fun ConversationParticipant.toGroupMemberUi(): GroupMemberUi = GroupMemberUi(
    id = profile.id.value,
    title = profile.displayName?.takeIf(String::isNotBlank) ?: "@${profile.username}",
    handle = "@${profile.username}",
    avatarUrl = profile.avatarUrl,
    role = role,
)
