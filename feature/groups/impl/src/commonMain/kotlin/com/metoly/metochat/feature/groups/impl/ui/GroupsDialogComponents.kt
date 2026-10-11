package com.metoly.metochat.feature.groups.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.groups.impl.resources.Res
import com.metoly.metochat.feature.groups.impl.resources.groups_action_add_members
import com.metoly.metochat.feature.groups.impl.resources.groups_action_add_selected
import com.metoly.metochat.feature.groups.impl.resources.groups_action_cancel
import com.metoly.metochat.feature.groups.impl.resources.groups_action_create
import com.metoly.metochat.feature.groups.impl.resources.groups_action_done
import com.metoly.metochat.feature.groups.impl.resources.groups_action_leave
import com.metoly.metochat.feature.groups.impl.resources.groups_action_save_name
import com.metoly.metochat.feature.groups.impl.resources.groups_add_friends_empty
import com.metoly.metochat.feature.groups.impl.resources.groups_choose_friends
import com.metoly.metochat.feature.groups.impl.resources.groups_create_title
import com.metoly.metochat.feature.groups.impl.resources.groups_friends_empty
import com.metoly.metochat.feature.groups.impl.resources.groups_group_name
import com.metoly.metochat.feature.groups.impl.resources.groups_group_untitled
import com.metoly.metochat.feature.groups.impl.resources.groups_members_title
import com.metoly.metochat.feature.groups.impl.resources.groups_settings_title
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun CreateGroupDialog(dialog: GroupDialogUi.Create, onAction: (GroupsAction) -> Unit) {
    AlertDialog(
        onDismissRequest = { onAction(GroupsAction.DismissDialog) },
        title = { Text(stringResource(Res.string.groups_create_title)) },
        text = {
            Column(modifier = Modifier.widthIn(max = 520.dp).heightIn(max = 560.dp)) {
                OutlinedTextField(
                    value = dialog.title,
                    onValueChange = { onAction(GroupsAction.CreateTitleChanged(it)) },
                    label = { Text(stringResource(Res.string.groups_group_name)) },
                    singleLine = true,
                    enabled = !dialog.isCreating,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(MetoSpacing.md))
                Text(stringResource(Res.string.groups_choose_friends), style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(MetoSpacing.xs))
                if (dialog.isFriendsLoading && dialog.friends.isEmpty()) {
                    CircularProgressIndicator(Modifier.padding(MetoSpacing.lg).size(24.dp))
                } else if (dialog.friends.isEmpty()) {
                    Text(
                        text = stringResource(Res.string.groups_friends_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = MetoSpacing.lg),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp),
                        verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
                    ) {
                        items(dialog.friends, key = GroupFriendUi::id) { friend ->
                            GroupFriendSelectionRow(
                                friend = friend,
                                selected = friend.id in dialog.selectedFriendIds,
                                enabled = !dialog.isCreating,
                                onClick = { onAction(GroupsAction.ToggleCreateFriend(friend.id)) },
                            )
                        }
                    }
                }
                FriendLoadMore(dialog.canLoadMoreFriends, dialog.friendLoadMoreStatus, onAction)
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onAction(GroupsAction.ConfirmCreate) },
                enabled = dialog.title.isNotBlank() && dialog.selectedFriendIds.isNotEmpty() && !dialog.isCreating,
            ) {
                if (dialog.isCreating) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Text(stringResource(Res.string.groups_action_create))
            }
        },
        dismissButton = {
            TextButton(onClick = { onAction(GroupsAction.DismissDialog) }, enabled = !dialog.isCreating) {
                Text(stringResource(Res.string.groups_action_cancel))
            }
        },
    )
}

@Composable
internal fun ManageGroupDialog(dialog: GroupDialogUi.Manage, onAction: (GroupsAction) -> Unit) {
    AlertDialog(
        onDismissRequest = { onAction(GroupsAction.DismissDialog) },
        title = { Text(stringResource(Res.string.groups_settings_title)) },
        text = {
            Column(
                modifier = Modifier
                    .widthIn(max = 560.dp)
                    .heightIn(max = 620.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (dialog.canManage) {
                    OutlinedTextField(
                        value = dialog.title,
                        onValueChange = { onAction(GroupsAction.ManageTitleChanged(it)) },
                        label = { Text(stringResource(Res.string.groups_group_name)) },
                        singleLine = true,
                        enabled = !dialog.isSavingTitle && !dialog.isSavingMembers,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextButton(
                        onClick = { onAction(GroupsAction.SaveTitle) },
                        enabled = dialog.title.isNotBlank() &&
                            dialog.title.trim() != dialog.currentTitle &&
                            !dialog.isSavingTitle,
                    ) {
                        if (dialog.isSavingTitle) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        else Text(stringResource(Res.string.groups_action_save_name))
                    }
                } else {
                    Text(
                        text = dialog.currentTitle.ifBlank { stringResource(Res.string.groups_group_untitled) },
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                Spacer(Modifier.height(MetoSpacing.xs))
                Text(stringResource(Res.string.groups_members_title), style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(MetoSpacing.xs))
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 210.dp),
                    verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
                ) {
                    items(dialog.members, key = GroupMemberUi::id) { member ->
                        GroupMemberRow(
                            member = member,
                            canManage = dialog.canManage && member.id != dialog.currentUserId,
                            enabled = !dialog.isSavingMembers,
                            onRoleChange = { role -> onAction(GroupsAction.ChangeRole(member.id, role)) },
                            onRemove = { onAction(GroupsAction.RemoveMember(member.id)) },
                        )
                    }
                }
                if (dialog.canManage) {
                    Spacer(Modifier.height(MetoSpacing.sm))
                    TextButton(
                        onClick = { onAction(GroupsAction.ToggleAddMembers) },
                        enabled = !dialog.isSavingMembers,
                    ) { Text(stringResource(Res.string.groups_action_add_members)) }
                    if (dialog.isAddingMembers) {
                        if (dialog.isFriendsLoading && dialog.friends.isEmpty()) {
                            CircularProgressIndicator(Modifier.padding(MetoSpacing.md).size(24.dp))
                        } else if (dialog.friends.isEmpty()) {
                            Text(
                                text = stringResource(Res.string.groups_add_friends_empty),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp),
                                verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
                            ) {
                                items(dialog.friends, key = GroupFriendUi::id) { friend ->
                                    GroupFriendSelectionRow(
                                        friend = friend,
                                        selected = friend.id in dialog.selectedFriendIds,
                                        enabled = !dialog.isSavingMembers,
                                        onClick = { onAction(GroupsAction.ToggleAddFriend(friend.id)) },
                                    )
                                }
                            }
                        }
                        FriendLoadMore(dialog.canLoadMoreFriends, dialog.friendLoadMoreStatus, onAction)
                        Button(
                            onClick = { onAction(GroupsAction.ConfirmAddMembers) },
                            enabled = dialog.selectedFriendIds.isNotEmpty() && !dialog.isSavingMembers,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (dialog.isSavingMembers) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            }
                            else Text(stringResource(Res.string.groups_action_add_selected))
                        }
                    }
                    TextButton(
                        onClick = { onAction(GroupsAction.RequestLeave) },
                        enabled = !dialog.isSavingTitle && !dialog.isSavingMembers,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text(stringResource(Res.string.groups_action_leave)) }
                } else {
                    Spacer(Modifier.height(MetoSpacing.sm))
                    TextButton(
                        onClick = { onAction(GroupsAction.RequestLeave) },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text(stringResource(Res.string.groups_action_leave)) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onAction(GroupsAction.DismissDialog) }) {
                Text(stringResource(Res.string.groups_action_done))
            }
        },
    )
}
