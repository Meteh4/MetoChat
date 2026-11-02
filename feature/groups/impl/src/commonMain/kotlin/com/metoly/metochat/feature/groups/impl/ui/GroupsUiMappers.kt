@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.groups.impl.ui

import com.metoly.metochat.core.model.conversation.ConversationParticipant
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.ui.time.MetoDateTimeFormatter
import kotlin.time.Instant
import kotlinx.datetime.TimeZone

internal fun ConversationPreview.toGroupRowUi(currentUserId: UserId?, now: Instant): GroupRowUi {
    val zone = TimeZone.currentSystemDefault()
    val sender = participants.firstOrNull { it.profile.id == lastMessage?.senderId }?.profile
    return GroupRowUi(
        id = id.value,
        title = title.orEmpty(),
        memberCount = participants.size,
        unreadCount = unreadCount,
        photoPath = groupPhotoPath,
        photoInline = groupPhotoInline,
        lastMessage = lastMessage,
        senderName = sender?.let { it.displayName?.takeIf(String::isNotBlank) ?: "@${it.username}" },
        senderAvatarUrl = sender?.avatarUrl,
        isLastMessageMine = currentUserId != null && lastMessage?.senderId == currentUserId,
        timestamp = MetoDateTimeFormatter.listTimestamp(
            lastMessage?.sentAt ?: lastActivityAt,
            zone,
            MetoDateTimeFormatter.localDate(now, zone),
        ),
    )
}

internal fun UserProfile.toGroupFriendUi(
    onlineUserIds: Set<UserId> = emptySet(),
): GroupFriendUi = GroupFriendUi(
    id = id.value,
    title = displayName?.takeIf(String::isNotBlank) ?: "@$username",
    handle = "@$username",
    avatarUrl = avatarUrl,
    isOnline = id in onlineUserIds,
)

internal fun ConversationParticipant.toGroupMemberUi(
    onlineUserIds: Set<UserId> = emptySet(),
    currentUserId: UserId? = null,
): GroupMemberUi = GroupMemberUi(
    id = profile.id.value,
    title = profile.displayName?.takeIf(String::isNotBlank) ?: "@${profile.username}",
    handle = "@${profile.username}",
    avatarUrl = profile.avatarUrl,
    role = role,
    isOnline = if (profile.id == currentUserId) null else profile.id in onlineUserIds,
)
