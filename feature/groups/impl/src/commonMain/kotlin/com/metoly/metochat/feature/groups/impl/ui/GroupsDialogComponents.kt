package com.metoly.metochat.feature.groups.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoTextField
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.paging.LoadMoreFooter
import com.metoly.metochat.core.ui.paging.LoadMoreNearEnd
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.feature.groups.impl.resources.Res
import com.metoly.metochat.feature.groups.impl.resources.groups_action_add_members
import com.metoly.metochat.feature.groups.impl.resources.groups_action_add_selected
import com.metoly.metochat.feature.groups.impl.resources.groups_action_cancel
import com.metoly.metochat.feature.groups.impl.resources.groups_action_done
import com.metoly.metochat.feature.groups.impl.resources.groups_action_leave
import com.metoly.metochat.feature.groups.impl.resources.groups_action_save_name
import com.metoly.metochat.feature.groups.impl.resources.groups_add_friends_empty
import com.metoly.metochat.feature.groups.impl.resources.groups_choose_friends
import com.metoly.metochat.feature.groups.impl.resources.groups_create_group
import com.metoly.metochat.feature.groups.impl.resources.groups_create_subtitle
import com.metoly.metochat.feature.groups.impl.resources.groups_create_title
import com.metoly.metochat.feature.groups.impl.resources.groups_friend_search
import com.metoly.metochat.feature.groups.impl.resources.groups_friends_empty
import com.metoly.metochat.feature.groups.impl.resources.groups_group_name
import com.metoly.metochat.feature.groups.impl.resources.groups_group_name_hint
import com.metoly.metochat.feature.groups.impl.resources.groups_group_untitled
import com.metoly.metochat.feature.groups.impl.resources.groups_manage_subtitle
import com.metoly.metochat.feature.groups.impl.resources.groups_member_count_many
import com.metoly.metochat.feature.groups.impl.resources.groups_member_count_one
import com.metoly.metochat.feature.groups.impl.resources.groups_members_title
import com.metoly.metochat.feature.groups.impl.resources.groups_search_clear
import com.metoly.metochat.feature.groups.impl.resources.groups_search_no_results
import com.metoly.metochat.feature.groups.impl.resources.groups_selected_count
import com.metoly.metochat.feature.groups.impl.resources.groups_settings_title
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private const val CONTENT_TYPE_FRIEND = "friend"
private const val CONTENT_TYPE_MEMBER = "member"
private const val CONTENT_TYPE_LOAD_MORE = "load_more"
private const val KEY_LOAD_MORE = "load_more_friends"

private val MemberListMaxHeight = MetoSpacing.xxxl * 4f + MetoSpacing.md
private val AddFriendListMaxHeight = MetoSpacing.xxxl * 3f + MetoSpacing.md

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CreateGroupSheet(dialog: GroupDialogUi.Create, onAction: (GroupsAction) -> Unit) {
    val isCreatingState = rememberUpdatedState(dialog.isCreating)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target -> !isCreatingState.value || target != SheetValue.Hidden },
    )
    val searchState = rememberTextFieldState()
    val query by remember(searchState) { derivedStateOf { searchState.text.toString().trim() } }
    val visibleFriends = remember(dialog.friends, query) {
        if (query.isBlank()) {
            dialog.friends
        } else {
            dialog.friends.filter { friend ->
                friend.title.contains(query, ignoreCase = true) || friend.handle.contains(query, ignoreCase = true)
            }
        }
    }
    val canCreate = dialog.title.isNotBlank() && dialog.selectedFriendIds.isNotEmpty() && !dialog.isCreating

    MetoGlassModalBottomSheet(
        onDismissRequest = { if (!isCreatingState.value) onAction(GroupsAction.DismissDialog) },
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .fillMaxHeight(SHEET_CONTENT_HEIGHT)
                .widthIn(max = MetoSpacing.formMaxWidth)
                .fillMaxWidth()
                .padding(horizontal = MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            GroupSheetHeader(
                title = stringResource(Res.string.groups_create_title),
                subtitle = stringResource(Res.string.groups_create_subtitle),
            )
            OutlinedTextField(
                value = dialog.title,
                onValueChange = { onAction(GroupsAction.CreateTitleChanged(it)) },
                label = { Text(stringResource(Res.string.groups_group_name)) },
                placeholder = { Text(stringResource(Res.string.groups_group_name_hint)) },
                singleLine = true,
                enabled = !dialog.isCreating,
                modifier = Modifier.fillMaxWidth(),
            )
            FriendPickerHeader(
                title = stringResource(Res.string.groups_choose_friends),
                selectedCount = dialog.selectedFriendIds.size,
            )
            if (dialog.friends.isNotEmpty() || dialog.isFriendsLoading) {
                FriendSearchField(state = searchState, enabled = !dialog.isCreating)
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                CreateGroupFriendPicker(
                    dialog = dialog,
                    visibleFriends = visibleFriends,
                    query = query,
                    onAction = onAction,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = MetoSpacing.lg),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm, Alignment.End),
            ) {
                TextButton(
                    onClick = { onAction(GroupsAction.DismissDialog) },
                    enabled = !dialog.isCreating,
                ) {
                    Text(stringResource(Res.string.groups_action_cancel))
                }
                MetoPrimaryButton(
                    text = stringResource(Res.string.groups_create_group),
                    onClick = { onAction(GroupsAction.ConfirmCreate) },
                    enabled = canCreate,
                    loading = dialog.isCreating,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ManageGroupSheet(dialog: GroupDialogUi.Manage, onAction: (GroupsAction) -> Unit) {
    val isBusyState = rememberUpdatedState(dialog.isSavingTitle || dialog.isSavingMembers)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target -> !isBusyState.value || target != SheetValue.Hidden },
    )
    MetoGlassModalBottomSheet(
        onDismissRequest = { if (!isBusyState.value) onAction(GroupsAction.DismissDialog) },
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .fillMaxHeight(SHEET_CONTENT_HEIGHT)
                .widthIn(max = MetoSpacing.formMaxWidth)
                .fillMaxWidth()
                .padding(horizontal = MetoSpacing.lg),
        ) {
            GroupSheetHeader(
                title = stringResource(Res.string.groups_settings_title),
                subtitle = stringResource(Res.string.groups_manage_subtitle),
            )
            Spacer(Modifier.height(MetoSpacing.md))
            ManageGroupContent(
                dialog = dialog,
                onAction = onAction,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
            TextButton(
                onClick = { onAction(GroupsAction.DismissDialog) },
                enabled = !isBusyState.value,
                modifier = Modifier.align(Alignment.End).padding(bottom = MetoSpacing.lg),
            ) {
                Text(stringResource(Res.string.groups_action_done))
            }
        }
    }
}

@Composable
private fun ManageGroupContent(
    dialog: GroupDialogUi.Manage,
    onAction: (GroupsAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        ManageGroupNameSection(dialog = dialog, onAction = onAction)
        ManageGroupMembersSection(dialog = dialog, onAction = onAction)
        if (dialog.canManage) ManageGroupAddMembersSection(dialog = dialog, onAction = onAction)
        LeaveGroupAction(dialog = dialog, onAction = onAction)
    }
}

@Composable
private fun ManageGroupNameSection(dialog: GroupDialogUi.Manage, onAction: (GroupsAction) -> Unit) {
    if (!dialog.canManage) {
        Text(
            text = dialog.currentTitle.ifBlank { stringResource(Res.string.groups_group_untitled) },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        return
    }

    OutlinedTextField(
        value = dialog.title,
        onValueChange = { onAction(GroupsAction.ManageTitleChanged(it)) },
        label = { Text(stringResource(Res.string.groups_group_name)) },
        placeholder = { Text(stringResource(Res.string.groups_group_name_hint)) },
        singleLine = true,
        enabled = !dialog.isSavingTitle && !dialog.isSavingMembers,
        modifier = Modifier.fillMaxWidth(),
    )
    TextButton(
        onClick = { onAction(GroupsAction.SaveTitle) },
        enabled = dialog.title.isNotBlank() &&
            dialog.title.trim() != dialog.currentTitle &&
            !dialog.isSavingTitle && !dialog.isSavingMembers,
    ) {
        if (dialog.isSavingTitle) {
            CircularProgressIndicator(Modifier.size(MetoSpacing.xl), strokeWidth = MetoSpacing.xxs)
        } else {
            Text(stringResource(Res.string.groups_action_save_name))
        }
    }
}

@Composable
private fun ManageGroupMembersSection(dialog: GroupDialogUi.Manage, onAction: (GroupsAction) -> Unit) {
    val memberCount = if (dialog.members.size == 1) {
        stringResource(Res.string.groups_member_count_one)
    } else {
        stringResource(Res.string.groups_member_count_many, dialog.members.size)
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(Res.string.groups_members_title), style = MaterialTheme.typography.titleSmall)
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Text(
                text = memberCount,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xxs),
            )
        }
    }
    LazyColumn(
        modifier = Modifier.fillMaxWidth().heightIn(max = MemberListMaxHeight),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
    ) {
        items(
            items = dialog.members,
            key = GroupMemberUi::id,
            contentType = { CONTENT_TYPE_MEMBER },
        ) { member ->
            GroupMemberRow(
                member = member,
                canManage = dialog.canManage && member.id != dialog.currentUserId,
                enabled = !dialog.isSavingMembers,
                onRoleChange = { role -> onAction(GroupsAction.ChangeRole(member.id, role)) },
                onRemove = { onAction(GroupsAction.RemoveMember(member.id)) },
            )
        }
    }
}

@Composable
private fun ManageGroupAddMembersSection(dialog: GroupDialogUi.Manage, onAction: (GroupsAction) -> Unit) {
    TextButton(
        onClick = { onAction(GroupsAction.ToggleAddMembers) },
        enabled = !dialog.isSavingMembers,
    ) {
        Icon(painter = painterResource(MetoIcons.Add), contentDescription = null)
        Spacer(Modifier.width(MetoSpacing.xs))
        Text(stringResource(Res.string.groups_action_add_members))
    }
    if (!dialog.isAddingMembers) return

    ManageAddFriendPicker(dialog = dialog, onAction = onAction)
    FriendLoadMore(dialog.canLoadMoreFriends, dialog.friendLoadMoreStatus, onAction)
    MetoPrimaryButton(
        text = stringResource(Res.string.groups_action_add_selected),
        onClick = { onAction(GroupsAction.ConfirmAddMembers) },
        enabled = dialog.selectedFriendIds.isNotEmpty() && !dialog.isSavingMembers,
        loading = dialog.isSavingMembers,
    )
}

@Composable
private fun ManageAddFriendPicker(dialog: GroupDialogUi.Manage, onAction: (GroupsAction) -> Unit) {
    when {
        dialog.isFriendsLoading && dialog.friends.isEmpty() -> Box(
            modifier = Modifier.fillMaxWidth().padding(MetoSpacing.lg),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(MetoSpacing.xl),
                strokeWidth = MetoSpacing.xxs,
            )
        }

        dialog.friends.isEmpty() -> Text(
            text = stringResource(Res.string.groups_add_friends_empty),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        else -> LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = AddFriendListMaxHeight),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
        ) {
            items(
                items = dialog.friends,
                key = GroupFriendUi::id,
                contentType = { CONTENT_TYPE_FRIEND },
            ) { friend ->
                GroupFriendSelectionRow(
                    friend = friend,
                    selected = friend.id in dialog.selectedFriendIds,
                    enabled = !dialog.isSavingMembers,
                    onClick = { onAction(GroupsAction.ToggleAddFriend(friend.id)) },
                )
            }
        }
    }
}

@Composable
private fun LeaveGroupAction(dialog: GroupDialogUi.Manage, onAction: (GroupsAction) -> Unit) {
    TextButton(
        onClick = { onAction(GroupsAction.RequestLeave) },
        enabled = !dialog.isSavingTitle && !dialog.isSavingMembers,
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
    ) {
        Text(stringResource(Res.string.groups_action_leave))
    }
}

@Composable
private fun CreateGroupFriendPicker(
    dialog: GroupDialogUi.Create,
    visibleFriends: List<GroupFriendUi>,
    query: String,
    onAction: (GroupsAction) -> Unit,
) {
    when {
        dialog.isFriendsLoading && dialog.friends.isEmpty() -> Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(Modifier.size(MetoSpacing.xl), strokeWidth = MetoSpacing.xxs)
        }

        dialog.friends.isEmpty() -> Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = MetoSpacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm, Alignment.CenterVertically),
        ) {
            Text(
                text = stringResource(Res.string.groups_friends_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            FriendLoadMore(dialog.canLoadMoreFriends, dialog.friendLoadMoreStatus, onAction)
        }

        visibleFriends.isEmpty() -> Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = MetoSpacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm, Alignment.CenterVertically),
        ) {
            Text(
                text = stringResource(Res.string.groups_search_no_results),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            FriendLoadMore(dialog.canLoadMoreFriends, dialog.friendLoadMoreStatus, onAction)
        }

        else -> {
            val listState = rememberLazyListState()
            LoadMoreNearEnd(
                listState = listState,
                canLoadMore = query.isBlank() && dialog.canLoadMoreFriends,
                status = dialog.friendLoadMoreStatus,
                onLoadMore = { onAction(GroupsAction.LoadMoreFriends) },
            )
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
            ) {
                items(
                    items = visibleFriends,
                    key = GroupFriendUi::id,
                    contentType = { CONTENT_TYPE_FRIEND },
                ) { friend ->
                    GroupFriendSelectionRow(
                        friend = friend,
                        selected = friend.id in dialog.selectedFriendIds,
                        enabled = !dialog.isCreating,
                        onClick = { onAction(GroupsAction.ToggleCreateFriend(friend.id)) },
                    )
                }
                if (query.isBlank() && dialog.friendLoadMoreStatus != LoadMoreStatus.Idle) {
                    item(key = KEY_LOAD_MORE, contentType = { CONTENT_TYPE_LOAD_MORE }) {
                        LoadMoreFooter(
                            status = dialog.friendLoadMoreStatus,
                            onRetry = { onAction(GroupsAction.RetryLoadMoreFriends) },
                        )
                    }
                } else if (query.isNotBlank() &&
                    (dialog.canLoadMoreFriends || dialog.friendLoadMoreStatus != LoadMoreStatus.Idle)
                ) {
                    item(key = KEY_LOAD_MORE, contentType = { CONTENT_TYPE_LOAD_MORE }) {
                        FriendLoadMore(dialog.canLoadMoreFriends, dialog.friendLoadMoreStatus, onAction)
                    }
                }
            }
        }
    }
}

@Composable
private fun FriendSearchField(state: TextFieldState, enabled: Boolean) {
    val hasText by remember(state) { derivedStateOf { state.text.isNotEmpty() } }
    val keyboard = LocalSoftwareKeyboardController.current
    MetoTextField(
        state = state,
        label = stringResource(Res.string.groups_friend_search),
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        leadingIcon = MetoIcons.Search,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        onKeyboardAction = { keyboard?.hide() },
        trailingIcon = if (hasText) {
            {
                IconButton(onClick = { state.clearText() }) {
                    Icon(
                        painter = painterResource(MetoIcons.Cancel),
                        contentDescription = stringResource(Res.string.groups_search_clear),
                    )
                }
            }
        } else {
            null
        },
    )
}

@Composable
private fun FriendPickerHeader(title: String, selectedCount: Int) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Text(
                text = stringResource(Res.string.groups_selected_count, selectedCount),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xxs),
            )
        }
    }
}

@Composable
private fun GroupSheetHeader(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs)) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private const val SHEET_CONTENT_HEIGHT = 0.88f
