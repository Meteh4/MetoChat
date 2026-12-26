@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.groups.impl.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.model.conversation.ConversationRole
import com.metoly.metochat.core.model.conversation.LastMessagePreview
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.ui.time.DateLabel
import kotlin.time.Instant
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

private val PreviewGroups = persistentListOf(
    GroupRowUi(
        id = "design-circle",
        title = "Design Circle",
        memberCount = 8,
        unreadCount = 3,
        senderName = "Riley",
        lastMessage = LastMessagePreview(
            id = MessageId("preview-message"),
            senderId = UserId("riley"),
            kind = MessageKind.Text,
            text = "See you tomorrow!",
            sentAt = Instant.parse("2026-10-08T14:05:00Z"),
        ),
        timestamp = DateLabel.Text("14:05"),
    ),
    GroupRowUi(
        id = "weekend-hikers",
        title = "Weekend Hikers",
        memberCount = 5,
        unreadCount = 0,
    ),
    GroupRowUi(
        id = "project-lantern",
        title = "Project Lantern",
        memberCount = 12,
        unreadCount = 1,
    ),
)

private val PreviewFriends = persistentListOf(
    GroupFriendUi(
        id = "riley",
        title = "Riley Chen",
        handle = "@rileychen",
        avatarUrl = null,
        isOnline = true,
    ),
    GroupFriendUi(
        id = "sana",
        title = "Sana Patel",
        handle = "@sanapatel",
        avatarUrl = null,
        isOnline = false,
    ),
    GroupFriendUi(
        id = "leo",
        title = "Leo Martin",
        handle = "@leomartin",
        avatarUrl = null,
        isOnline = true,
    ),
)

private val PreviewMembers = persistentListOf(
    GroupMemberUi(
        id = "current-user",
        title = "Alex Morgan",
        handle = "@alexmorgan",
        avatarUrl = null,
        role = ConversationRole.Admin,
        isOnline = null,
    ),
    GroupMemberUi(
        id = "riley",
        title = "Riley Chen",
        handle = "@rileychen",
        avatarUrl = null,
        role = ConversationRole.Admin,
        isOnline = true,
    ),
    GroupMemberUi(
        id = "sana",
        title = "Sana Patel",
        handle = "@sanapatel",
        avatarUrl = null,
        role = ConversationRole.Member,
        isOnline = false,
    ),
)

private val PreviewCreateDialog = GroupDialogUi.Create(
    title = "Weekend planners",
    selectedFriendIds = setOf("sana"),
    friends = PreviewFriends,
    isFriendsLoading = false,
    canLoadMoreFriends = false,
    friendLoadMoreStatus = LoadMoreStatus.Idle,
    isCreating = false,
    hasFriends = true,
    selectedFriends = PreviewFriends.filter { it.id == "sana" }.toImmutableList(),
)

private val PreviewManageDialog = GroupDialogUi.Manage(
    groupId = "design-circle",
    title = "Design Circle",
    members = PreviewMembers,
    adminCount = 2,
    canManage = true,
    currentUserId = "alex",
    notifications = GroupNotificationsUi(isMuted = true, mutedUntil = MuteEndUi.Today(time = "18:30"), isSaving = false),
    friends = PreviewFriends,
    isFriendsLoading = false,
    selectedFriendIds = emptySet(),
    canLoadMoreFriends = false,
    friendLoadMoreStatus = LoadMoreStatus.Idle,
    isAddingMembers = false,
    isSavingTitle = false,
    isSavingMembers = false,
    hasFriends = true,
)

@Preview
@Composable
private fun GroupsLightPreview() {
    GroupsPreview(darkTheme = false)
}

@Preview
@Composable
private fun GroupsDarkPreview() {
    GroupsPreview(darkTheme = true)
}

@Preview(name = "Groups welcome — light")
@Composable
private fun GroupsEmptyLightPreview() {
    GroupsPreview(darkTheme = false, empty = true)
}

@Preview(name = "Groups welcome — dark")
@Composable
private fun GroupsEmptyDarkPreview() {
    GroupsPreview(darkTheme = true, empty = true)
}

@Preview(name = "Groups welcome — compact", widthDp = 320, heightDp = 568)
@Composable
private fun GroupsEmptyCompactPreview() {
    GroupsPreview(darkTheme = false, empty = true)
}

@Preview(name = "Groups without local data — offline")
@Composable
private fun GroupsOfflineEmptyPreview() {
    GroupsPreview(darkTheme = false, empty = true, isOffline = true)
}

@Preview
@Composable
private fun CreateGroupLightPreview() {
    GroupsPreview(darkTheme = false, dialog = PreviewCreateDialog)
}

@Preview
@Composable
private fun CreateGroupDarkPreview() {
    GroupsPreview(darkTheme = true, dialog = PreviewCreateDialog)
}

@Preview
@Composable
private fun ManageGroupLightPreview() {
    GroupsPreview(darkTheme = false, dialog = PreviewManageDialog)
}

@Preview
@Composable
private fun ManageGroupDarkPreview() {
    GroupsPreview(darkTheme = true, dialog = PreviewManageDialog)
}

@Composable
private fun GroupsPreview(darkTheme: Boolean, dialog: GroupDialogUi? = null, empty: Boolean = false, isOffline: Boolean = false) {
    MetoChatTheme(darkTheme = darkTheme) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            GroupsScreen(
                state = GroupsUiState(
                    isLoading = false,
                    groups = if (empty) persistentListOf() else PreviewGroups,
                    isOffline = isOffline,
                    dialog = dialog,
                ),
                toastState = MetoToastState(),
                onOpenChat = {},
                onAction = {},
            )
        }
    }
}


@Preview(name = "Group info — administrator — light")
@Composable
private fun GroupInfoAdminLightPreview() {
    MetoChatTheme(darkTheme = false) {
        GroupInfoScreen(
            state = GroupsUiState(isLoading = false, dialog = PreviewManageDialog),
            toastState = MetoToastState(), onAction = {}, onBack = {}, onPickGroupPhoto = {},
        )
    }
}

@Preview(name = "Group info — member — dark")
@Composable
private fun GroupInfoMemberDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        GroupInfoScreen(
            state = GroupsUiState(isLoading = false, dialog = PreviewManageDialog.copy(canManage = false)),
            toastState = MetoToastState(), onAction = {}, onBack = {}, onPickGroupPhoto = {},
        )
    }
}

@Preview(name = "Group info — loading")
@Composable
private fun GroupInfoLoadingPreview() {
    MetoChatTheme(darkTheme = false) {
        GroupInfoScreen(
            state = GroupsUiState(isLoading = true), toastState = MetoToastState(),
            onAction = {}, onBack = {}, onPickGroupPhoto = {},
        )
    }
}
