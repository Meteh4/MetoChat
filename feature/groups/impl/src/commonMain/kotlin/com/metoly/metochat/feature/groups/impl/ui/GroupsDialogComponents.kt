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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoSecondaryButton
import com.metoly.metochat.core.designsystem.component.MetoTextField
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.effect.OnTextEdited
import com.metoly.metochat.core.ui.paging.LoadMoreFooter
import com.metoly.metochat.core.ui.paging.LoadMoreNearEnd
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.user.MetoUserSearch
import com.metoly.metochat.feature.groups.impl.resources.Res
import com.metoly.metochat.feature.groups.impl.resources.groups_action_add_members
import com.metoly.metochat.feature.groups.impl.resources.groups_action_add_selected
import com.metoly.metochat.feature.groups.impl.resources.groups_action_hide_friends
import com.metoly.metochat.feature.groups.impl.resources.groups_action_leave
import com.metoly.metochat.feature.groups.impl.resources.groups_action_save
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
import com.metoly.metochat.feature.groups.impl.resources.groups_member_subtitle
import com.metoly.metochat.feature.groups.impl.resources.groups_members_title
import com.metoly.metochat.feature.groups.impl.resources.groups_photo_change
import com.metoly.metochat.feature.groups.impl.resources.groups_photo_change_description
import com.metoly.metochat.feature.groups.impl.resources.groups_photo_title
import com.metoly.metochat.feature.groups.impl.resources.groups_search_clear
import com.metoly.metochat.feature.groups.impl.resources.groups_search_no_results
import com.metoly.metochat.feature.groups.impl.resources.groups_selected_count
import com.metoly.metochat.feature.groups.impl.resources.groups_settings_title
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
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
    FriendQueryEffect(state = searchState, onAction = onAction)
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
            GroupNameField(
                value = dialog.title,
                enabled = !dialog.isCreating,
                onValueChange = { onAction(GroupsAction.CreateTitleChanged(it)) },
            )
            FriendPickerHeader(
                title = stringResource(Res.string.groups_choose_friends),
                selectedCount = dialog.selectedFriendIds.size,
            )
            // The box stays put while a search runs: a query that matches nobody must not take away
            // the very field that is being typed into.
            if (dialog.hasFriends || dialog.isFriendsLoading) {
                FriendSearchField(state = searchState, enabled = !dialog.isCreating)
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                CreateGroupFriendPicker(dialog = dialog, onAction = onAction)
            }
            MetoPrimaryButton(
                text = stringResource(Res.string.groups_create_group),
                onClick = { onAction(GroupsAction.ConfirmCreate) },
                enabled = canCreate,
                loading = dialog.isCreating,
                modifier = Modifier.padding(bottom = MetoSpacing.lg),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ManageGroupSheet(
    dialog: GroupDialogUi.Manage,
    onAction: (GroupsAction) -> Unit,
    onPickGroupPhoto: () -> Unit,
) {
    val isBusyState = rememberUpdatedState(dialog.isSavingTitle || dialog.isSavingMembers || dialog.isSavingPhoto)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target -> !isBusyState.value || target != SheetValue.Hidden },
    )
    val canSaveName = dialog.canManage &&
        dialog.title.isNotBlank() &&
        dialog.title.trim() != dialog.currentTitle &&
        !dialog.isSavingTitle &&
        !dialog.isSavingMembers &&
        !dialog.isSavingPhoto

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
                subtitle = stringResource(
                    if (dialog.canManage) Res.string.groups_manage_subtitle
                    else Res.string.groups_member_subtitle,
                ),
            )
            Spacer(Modifier.height(MetoSpacing.md))
            GroupSettingsIdentityCard(dialog = dialog)
            Spacer(Modifier.height(MetoSpacing.md))
            ManageGroupContent(
                dialog = dialog,
                onAction = onAction,
                onPickGroupPhoto = onPickGroupPhoto,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
            if (dialog.canManage) {
                MetoPrimaryButton(
                    text = stringResource(Res.string.groups_action_save),
                    onClick = { onAction(GroupsAction.SaveTitle) },
                    enabled = canSaveName,
                    loading = dialog.isSavingTitle,
                    modifier = Modifier.padding(bottom = MetoSpacing.lg),
                )
            } else {
                Spacer(Modifier.height(MetoSpacing.lg))
            }
        }
    }
}

@Composable
private fun GroupSettingsIdentityCard(dialog: GroupDialogUi.Manage) {
    val colors = MaterialTheme.colorScheme
    val title = dialog.currentTitle.ifBlank { stringResource(Res.string.groups_group_untitled) }
    val memberCount = if (dialog.members.size == 1) {
        stringResource(Res.string.groups_member_count_one)
    } else {
        stringResource(Res.string.groups_member_count_many, dialog.members.size)
    }
    Surface(
        shape = MaterialTheme.shapes.large,
        color = colors.primaryContainer,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(MetoSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
        ) {
            Surface(
                shape = CircleShape,
                color = colors.onPrimaryContainer.copy(alpha = GROUP_ICON_BACKGROUND_ALPHA),
            ) {
                Box(modifier = Modifier.size(MetoSpacing.xxxl), contentAlignment = Alignment.Center) {
                    Icon(
                        painter = painterResource(MetoIcons.Groups),
                        contentDescription = null,
                        tint = colors.onPrimaryContainer,
                        modifier = Modifier.size(MetoSpacing.xl),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = memberCount,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onPrimaryContainer.copy(alpha = GROUP_SUMMARY_TEXT_ALPHA),
                )
            }
        }
    }
}

@Composable
private fun ManageGroupContent(
    dialog: GroupDialogUi.Manage,
    onAction: (GroupsAction) -> Unit,
    onPickGroupPhoto: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.md),
    ) {
        ManageGroupPhotoSection(
            dialog = dialog,
            onPickGroupPhoto = onPickGroupPhoto,
        )
        if (dialog.canManage) ManageGroupNameSection(dialog = dialog, onAction = onAction)
        ManageGroupMembersSection(dialog = dialog, onAction = onAction)
        if (dialog.canManage) ManageGroupAddMembersSection(dialog = dialog, onAction = onAction)
        LeaveGroupAction(dialog = dialog, onAction = onAction)
    }
}

@Composable
private fun ManageGroupPhotoSection(
    dialog: GroupDialogUi.Manage,
    onPickGroupPhoto: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(MetoSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
        ) {
            GroupPhotoAvatar(
                photoPath = dialog.photoPath,
                size = MetoSpacing.touchTarget + MetoSpacing.lg,
                contentDescription = stringResource(Res.string.groups_photo_title),
            )
            Text(
                text = stringResource(Res.string.groups_photo_title),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            if (dialog.canManage) {
                FilledTonalButton(
                    onClick = onPickGroupPhoto,
                    enabled = !dialog.isSavingPhoto && !dialog.isSavingTitle && !dialog.isSavingMembers,
                ) {
                    if (dialog.isSavingPhoto) {
                        CircularProgressIndicator(Modifier.size(MetoSpacing.md), strokeWidth = MetoSpacing.xxs)
                    } else {
                        Icon(
                            painter = painterResource(MetoIcons.Edit),
                            contentDescription = stringResource(Res.string.groups_photo_change_description),
                        )
                    }
                    Spacer(Modifier.width(MetoSpacing.xs))
                    Text(stringResource(Res.string.groups_photo_change))
                }
            }
        }
    }
}

@Composable
private fun ManageGroupNameSection(dialog: GroupDialogUi.Manage, onAction: (GroupsAction) -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(MetoSpacing.md)) {
            GroupNameField(
                value = dialog.title,
                enabled = !dialog.isSavingTitle && !dialog.isSavingMembers && !dialog.isSavingPhoto,
                onValueChange = { onAction(GroupsAction.ManageTitleChanged(it)) },
            )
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
    Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs)) {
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
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = MemberListMaxHeight)
                    .padding(horizontal = MetoSpacing.xs, vertical = MetoSpacing.xxs),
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
                        enabled = !dialog.isSavingMembers && !dialog.isSavingPhoto,
                        onRoleChange = { role -> onAction(GroupsAction.ChangeRole(member.id, role)) },
                        onRemove = { onAction(GroupsAction.RemoveMember(member.id)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ManageGroupAddMembersSection(dialog: GroupDialogUi.Manage, onAction: (GroupsAction) -> Unit) {
    FilledTonalButton(
        onClick = { onAction(GroupsAction.ToggleAddMembers) },
        enabled = !dialog.isSavingMembers && !dialog.isSavingPhoto,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Icon(
            painter = painterResource(if (dialog.isAddingMembers) MetoIcons.Close else MetoIcons.Add),
            contentDescription = null,
        )
        Spacer(Modifier.width(MetoSpacing.xs))
        Text(
            stringResource(
                if (dialog.isAddingMembers) Res.string.groups_action_hide_friends
                else Res.string.groups_action_add_members,
            ),
        )
    }
    if (!dialog.isAddingMembers) return

    val searchState = rememberTextFieldState()
    FriendQueryEffect(state = searchState, onAction = onAction)
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(MetoSpacing.xs)) {
            if (dialog.hasFriends) {
                FriendSearchField(
                    state = searchState,
                    enabled = !dialog.isSavingMembers && !dialog.isSavingPhoto,
                )
            }
            ManageAddFriendPicker(dialog = dialog, onAction = onAction)
        }
    }
    FriendLoadMore(dialog.canLoadMoreFriends, dialog.friendLoadMoreStatus, onAction)
    MetoSecondaryButton(
        text = stringResource(Res.string.groups_action_add_selected),
        onClick = { onAction(GroupsAction.ConfirmAddMembers) },
        enabled = dialog.selectedFriendIds.isNotEmpty() && !dialog.isSavingMembers && !dialog.isSavingPhoto,
        loading = dialog.isSavingMembers,
        icon = { Icon(painter = painterResource(MetoIcons.Add), contentDescription = null) },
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
            text = stringResource(
                if (dialog.friendQuery.isBlank()) Res.string.groups_add_friends_empty
                else Res.string.groups_search_no_results,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(MetoSpacing.md),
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
                    enabled = !dialog.isSavingMembers && !dialog.isSavingPhoto,
                    onClick = { onAction(GroupsAction.ToggleAddFriend(friend.id)) },
                )
            }
        }
    }
}

@Composable
private fun LeaveGroupAction(dialog: GroupDialogUi.Manage, onAction: (GroupsAction) -> Unit) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    TextButton(
        onClick = { onAction(GroupsAction.RequestLeave) },
        enabled = !dialog.isSavingTitle && !dialog.isSavingMembers && !dialog.isSavingPhoto,
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Icon(painter = painterResource(MetoIcons.Logout), contentDescription = null)
        Spacer(Modifier.width(MetoSpacing.xs))
        Text(stringResource(Res.string.groups_action_leave))
    }
}

private val GroupNameInputTransformation: InputTransformation = InputTransformation.maxLength(MAX_GROUP_NAME_LENGTH)

@Composable
private fun GroupNameField(value: String, enabled: Boolean, onValueChange: (String) -> Unit) {
    val state = rememberTextFieldState(initialText = value)
    LaunchedEffect(value) {
        if (state.text.toString() != value) state.setTextAndPlaceCursorAtEnd(value)
    }
    OnTextEdited(state) { onValueChange(state.text.toString()) }
    val keyboard = LocalSoftwareKeyboardController.current
    MetoTextField(
        state = state,
        label = stringResource(Res.string.groups_group_name),
        supportingText = stringResource(Res.string.groups_group_name_hint),
        enabled = enabled,
        leadingIcon = MetoIcons.Groups,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Words,
            imeAction = ImeAction.Done,
        ),
        onKeyboardAction = { keyboard?.hide() },
        inputTransformation = GroupNameInputTransformation,
    )
}

@Composable
private fun CreateGroupFriendPicker(dialog: GroupDialogUi.Create, onAction: (GroupsAction) -> Unit) {
    when {
        dialog.isFriendsLoading && dialog.friends.isEmpty() -> Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(Modifier.size(MetoSpacing.xl), strokeWidth = MetoSpacing.xxs)
        }

        // Nothing to list: with a query running it means the search found nobody, without one it
        // means there are no friends yet.
        dialog.friends.isEmpty() -> Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = MetoSpacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm, Alignment.CenterVertically),
        ) {
            Text(
                text = stringResource(
                    if (dialog.friendQuery.isBlank()) Res.string.groups_friends_empty
                    else Res.string.groups_search_no_results,
                ),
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
                canLoadMore = dialog.canLoadMoreFriends,
                status = dialog.friendLoadMoreStatus,
                onLoadMore = { onAction(GroupsAction.LoadMoreFriends) },
            )
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = listState,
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
                        enabled = !dialog.isCreating,
                        onClick = { onAction(GroupsAction.ToggleCreateFriend(friend.id)) },
                    )
                }
                if (dialog.friendLoadMoreStatus != LoadMoreStatus.Idle) {
                    item(key = KEY_LOAD_MORE, contentType = { CONTENT_TYPE_LOAD_MORE }) {
                        LoadMoreFooter(
                            status = dialog.friendLoadMoreStatus,
                            onRetry = { onAction(GroupsAction.RetryLoadMoreFriends) },
                        )
                    }
                } else if (dialog.canLoadMoreFriends) {
                    item(key = KEY_LOAD_MORE, contentType = { CONTENT_TYPE_LOAD_MORE }) {
                        FriendLoadMore(dialog.canLoadMoreFriends, dialog.friendLoadMoreStatus, onAction)
                    }
                }
            }
        }
    }
}

/**
 * Reports what a friend search box settled on; the keystrokes stay in the field (R-PERF-10) and the
 * ViewModel hears one query per pause — that query is what the server searches for.
 */
@OptIn(FlowPreview::class)
@Composable
private fun FriendQueryEffect(state: TextFieldState, onAction: (GroupsAction) -> Unit) {
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }
            .map(MetoUserSearch::normalize)
            .distinctUntilChanged()
            .debounce(MetoUserSearch.DEBOUNCE_MILLIS)
            .collect { query -> onAction(GroupsAction.FriendQueryChanged(query)) }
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
private const val MAX_GROUP_NAME_LENGTH = 64
private const val GROUP_ICON_BACKGROUND_ALPHA = 0.12f
private const val GROUP_SUMMARY_TEXT_ALPHA = 0.78f
