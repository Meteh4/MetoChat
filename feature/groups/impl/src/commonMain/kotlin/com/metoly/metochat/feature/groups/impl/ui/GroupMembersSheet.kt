@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.groups.impl.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoSettingTile
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.rememberMetoModalBottomSheetState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.groups.impl.resources.Res
import com.metoly.metochat.feature.groups.impl.resources.groups_action_add_count
import com.metoly.metochat.feature.groups.impl.resources.groups_action_add_members
import com.metoly.metochat.feature.groups.impl.resources.groups_action_add_selected
import com.metoly.metochat.feature.groups.impl.resources.groups_action_back
import com.metoly.metochat.feature.groups.impl.resources.groups_add_friends_empty
import com.metoly.metochat.feature.groups.impl.resources.groups_add_members_subtitle
import com.metoly.metochat.feature.groups.impl.resources.groups_members_subtitle_admin
import com.metoly.metochat.feature.groups.impl.resources.groups_members_subtitle_member
import com.metoly.metochat.feature.groups.impl.resources.groups_members_title
import com.metoly.metochat.feature.groups.impl.resources.groups_settings_summary
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private const val CONTENT_TYPE_ADD = "add"
private const val CONTENT_TYPE_MEMBER = "member"
private const val KEY_ADD = "add_members"

/**
 * Everyone in the group, as tiles: administrators first, the signed-in user marked, and for an
 * administrator a menu on each other member (the administrator role, removal — confirmed over the
 * sheet). The first tile adds friends: it pushes the friend picker in over the list, as a screen
 * is pushed, with a back arrow to return; the picker closes by itself once the friends are in.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GroupMembersSheet(
    dialog: GroupDialogUi.Manage,
    toastState: MetoToastState,
    onAction: (GroupsAction) -> Unit,
) {
    val isBusyState = rememberUpdatedState(dialog.isSavingMembers)
    val sheetState = rememberMetoModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target -> !isBusyState.value || target != SheetValue.Hidden },
    )

    MetoGlassModalBottomSheet(
        onDismissRequest = { if (!isBusyState.value) onAction(GroupsAction.CloseSettingsPage) },
        sheetState = sheetState,
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .fillMaxHeight(SHEET_CONTENT_HEIGHT)
                .widthIn(max = MetoSpacing.formMaxWidth)
                .fillMaxWidth(),
        ) {
            MembersPages(dialog = dialog, onAction = onAction)
            GroupSheetToast(toastState)
        }
    }
}

/** The members list, or the friend picker pushed in over it. */
@Composable
private fun MembersPages(dialog: GroupDialogUi.Manage, onAction: (GroupsAction) -> Unit) {
    val motion = MaterialTheme.motionScheme
    AnimatedContent(
        targetState = dialog.isAddingMembers,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            // Forward pushes the picker in from the end; back slides it out again.
            val direction = if (targetState) 1 else -1
            val slideSpec = motion.defaultSpatialSpec<IntOffset>()
            val fadeSpec = motion.defaultEffectsSpec<Float>()
            val enter = slideInHorizontally(slideSpec) { width -> width / PUSH_DISTANCE_FRACTION * direction }
            val exit = slideOutHorizontally(slideSpec) { width -> -width / PUSH_DISTANCE_FRACTION * direction }
            (enter + fadeIn(fadeSpec)) togetherWith (exit + fadeOut(fadeSpec))
        },
        label = "groupMembersPage",
    ) { isAddingMembers ->
        if (isAddingMembers) {
            AddMembersPage(dialog = dialog, onAction = onAction)
        } else {
            MembersPage(dialog = dialog, onAction = onAction)
        }
    }
}

@Composable
private fun MembersPage(dialog: GroupDialogUi.Manage, onAction: (GroupsAction) -> Unit) {
    Column(modifier = Modifier.fillMaxSize().padding(horizontal = MetoSpacing.lg)) {
        GroupSheetHeader(
            title = stringResource(Res.string.groups_members_title),
            subtitle = stringResource(
                if (dialog.canManage) {
                    Res.string.groups_members_subtitle_admin
                } else {
                    Res.string.groups_members_subtitle_member
                },
            ),
        )
        Text(
            text = stringResource(
                Res.string.groups_settings_summary,
                memberCountText(dialog.members.size),
                adminCountText(dialog.adminCount),
            ),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = MetoSpacing.xs),
        )
        Spacer(Modifier.height(MetoSpacing.md))
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            if (dialog.canManage) {
                item(key = KEY_ADD, contentType = CONTENT_TYPE_ADD) {
                    MetoSettingTile(
                        title = stringResource(Res.string.groups_action_add_members),
                        onClick = { onAction(GroupsAction.ToggleAddMembers) },
                        icon = MetoIcons.PersonAdd,
                        tint = MetoSettingColors.Members,
                        supportingText = stringResource(Res.string.groups_add_members_subtitle),
                        enabled = !dialog.isSavingMembers,
                    )
                }
            }
            items(items = dialog.members, key = GroupMemberUi::id, contentType = { CONTENT_TYPE_MEMBER }) { member ->
                GroupMemberRow(
                    member = member,
                    isCurrentUser = member.id == dialog.currentUserId,
                    canManage = dialog.canManage && member.id != dialog.currentUserId,
                    enabled = !dialog.isSavingMembers,
                    onRoleChange = { role -> onAction(GroupsAction.ChangeRole(member.id, role)) },
                    onRemove = { onAction(GroupsAction.RemoveMember(member.id)) },
                    // Another member's contact info (ADR 0029); one's own profile is the Profile tab.
                    onOpen = { onAction(GroupsAction.OpenMember(member.id)) }
                        .takeIf { member.id != dialog.currentUserId },
                )
            }
        }
    }
}

@Composable
private fun AddMembersPage(dialog: GroupDialogUi.Manage, onAction: (GroupsAction) -> Unit) {
    val searchState = rememberTextFieldState()
    val listState = rememberLazyListState()
    FriendQueryEffect(state = searchState, onAction = onAction)
    val selectedCount = dialog.selectedFriendIds.size
    val isSaving = dialog.isSavingMembers
    val emptyText = stringResource(Res.string.groups_add_friends_empty)

    GroupFriendPickerEffects(
        listState = listState,
        friendsCount = dialog.friends.size,
        isLoading = dialog.isFriendsLoading,
        canLoadMore = dialog.canLoadMoreFriends,
        loadMoreStatus = dialog.friendLoadMoreStatus,
        onAction = onAction,
    )

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = MetoSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(bottom = MetoSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            item(key = "add_members_header", contentType = "add_members_header") {
                Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
                        ) {
                            IconButton(onClick = { onAction(GroupsAction.ToggleAddMembers) }, enabled = !isSaving) {
                                Icon(
                                    painter = painterResource(MetoIcons.ArrowBack),
                                    contentDescription = stringResource(Res.string.groups_action_back),
                                )
                            }
                            GroupSheetHeader(
                                title = stringResource(Res.string.groups_action_add_members),
                                subtitle = stringResource(Res.string.groups_add_members_subtitle),
                                modifier = Modifier.weight(1f),
                            )
                        }
                        SelectedFriendsStrip(
                            friends = dialog.selectedFriends,
                            enabled = !isSaving,
                            onRemove = { onAction(GroupsAction.ToggleAddFriend(it)) },
                        )
                    }
                    // The box stays put while a search runs: a query that matches nobody must not take away
                    // the very field that is being typed into.
                    if (dialog.hasFriends || dialog.isFriendsLoading) {
                        FriendSearchField(state = searchState, enabled = !isSaving)
                    }
                }
            }
            groupFriendPickerItems(
                friends = dialog.friends,
                selectedFriendIds = dialog.selectedFriendIds,
                isLoading = dialog.isFriendsLoading,
                enabled = !isSaving,
                query = dialog.friendQuery,
                emptyText = emptyText,
                canLoadMore = dialog.canLoadMoreFriends,
                loadMoreStatus = dialog.friendLoadMoreStatus,
                onToggle = { onAction(GroupsAction.ToggleAddFriend(it)) },
                onAction = onAction,
            )
        }
        MetoPrimaryButton(
            text = if (selectedCount == 0) {
                stringResource(Res.string.groups_action_add_selected)
            } else {
                stringResource(Res.string.groups_action_add_count, selectedCount)
            },
            onClick = { onAction(GroupsAction.ConfirmAddMembers) },
            enabled = selectedCount > 0 && !isSaving,
            loading = isSaving,
            icon = { Icon(painter = painterResource(MetoIcons.PersonAdd), contentDescription = null) },
            modifier = Modifier.padding(bottom = MetoSpacing.lg),
        )
    }
}

/** How far the pushed page travels while fading: a quarter of the width, as the chat's pages do. */
private const val PUSH_DISTANCE_FRACTION = 4
