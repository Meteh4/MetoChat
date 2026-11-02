@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.groups.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import com.metoly.metochat.core.designsystem.component.MetoCheckbox
import com.metoly.metochat.core.designsystem.component.MetoDropdownMenu
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.conversation.ConversationRole
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.ui.avatar.MetoAvatar
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.user.UserTile
import com.metoly.metochat.feature.groups.impl.resources.Res
import com.metoly.metochat.feature.groups.impl.resources.groups_action_load_more_friends
import com.metoly.metochat.feature.groups.impl.resources.groups_action_make_admin
import com.metoly.metochat.feature.groups.impl.resources.groups_action_make_member
import com.metoly.metochat.feature.groups.impl.resources.groups_action_remove_member
import com.metoly.metochat.feature.groups.impl.resources.groups_group_menu
import com.metoly.metochat.feature.groups.impl.resources.groups_role_admin_short
import com.metoly.metochat.feature.groups.impl.resources.groups_you
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * The group's photo: native MLS inline bytes ([photoInline]), a legacy path ([photoPath]),
 * a freshly picked local file ([localUri]), or the groups glyph while there is neither.
 */
@Composable
internal fun GroupPhotoAvatar(
    photoPath: String?,
    size: Dp,
    contentDescription: String? = null,
    localUri: String? = null,
    modifier: Modifier = Modifier,
    groupId: String? = null,
    photoInline: String? = null,
) {
    MetoAvatar(
        modifier = modifier,
        groupId = groupId,
        imageUrl = if (localUri == null) photoInline else null,
        imageSource = localUri?.let(MediaSource::Local)
            ?: photoPath?.takeIf { photoInline == null }?.let(MediaSource::Remote),
        contentDescription = contentDescription,
        size = size,
        placeholderPainter = painterResource(MetoIcons.Groups),
    )
}

/** A friend who can be picked for the group: a person tile that is a checkbox, lit when chosen. */
@Composable
internal fun GroupFriendSelectionRow(
    friend: GroupFriendUi,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val haptics = rememberMetoHaptics()
    UserTile(
        title = friend.title,
        avatarUrl = friend.avatarUrl,
        userId = friend.id,
        supportingText = friend.handle,
        isOnline = friend.isOnline,
        onClick = {
            haptics.toggled(!selected)
            onClick()
        },
        enabled = enabled,
        selected = selected,
        role = Role.Checkbox,
        // The tile owns the toggle; the box only shows it.
        trailing = { MetoCheckbox(checked = selected, onCheckedChange = null, enabled = enabled) },
    )
}

/**
 * One member of the group as a person tile: avatar, name and handle, an "Admin" pill for
 * administrators and a "You" pill for the signed-in user. With [canManage] the tile ends in the
 * app's menu — the administrator role one way or the other, and removal, which the caller confirms.
 */
@Composable
internal fun GroupMemberRow(
    member: GroupMemberUi,
    isCurrentUser: Boolean,
    canManage: Boolean,
    enabled: Boolean,
    onRoleChange: (ConversationRole) -> Unit,
    onRemove: () -> Unit,
    onOpen: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val isAdmin = member.role == ConversationRole.Admin
    UserTile(
        title = member.title,
        avatarUrl = member.avatarUrl,
        userId = member.id,
        supportingText = member.handle,
        isOnline = if (isCurrentUser) null else member.isOnline,
        onClick = onOpen,
        enabled = enabled,
        trailing = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
            ) {
                if (isAdmin) {
                    MemberPill(
                        text = stringResource(Res.string.groups_role_admin_short),
                        containerColor = colors.primaryContainer,
                        contentColor = colors.onPrimaryContainer,
                    )
                }
                if (isCurrentUser) {
                    MemberPill(
                        text = stringResource(Res.string.groups_you),
                        containerColor = colors.secondaryContainer,
                        contentColor = colors.onSecondaryContainer,
                    )
                }
                if (canManage) {
                    MemberMenu(isAdmin = isAdmin, enabled = enabled, onRoleChange = onRoleChange, onRemove = onRemove)
                }
            }
        },
    )
}

@Composable
private fun MemberMenu(
    isAdmin: Boolean,
    enabled: Boolean,
    onRoleChange: (ConversationRole) -> Unit,
    onRemove: () -> Unit,
) {
    var isMenuOpen by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { isMenuOpen = true }, enabled = enabled) {
            Icon(
                painter = painterResource(MetoIcons.MoreVert),
                contentDescription = stringResource(Res.string.groups_group_menu),
            )
        }
        MetoDropdownMenu(expanded = isMenuOpen, onDismissRequest = { isMenuOpen = false }) {
            if (isAdmin) {
                item(Res.string.groups_action_make_member, icon = MetoIcons.Person) {
                    onRoleChange(ConversationRole.Member)
                }
            } else {
                item(Res.string.groups_action_make_admin, icon = MetoIcons.Star) {
                    onRoleChange(ConversationRole.Admin)
                }
                item(
                    Res.string.groups_action_remove_member,
                    icon = MetoIcons.Delete,
                    isDestructive = true,
                    onClick = onRemove,
                )
            }
        }
    }
}

/** A small label pill: "Admin", "You". */
@Composable
private fun MemberPill(text: String, containerColor: Color, contentColor: Color) {
    Surface(shape = CircleShape, color = containerColor, contentColor = contentColor) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xxs),
        )
    }
}

@Composable
internal fun FriendLoadMore(
    canLoadMore: Boolean,
    status: LoadMoreStatus,
    onAction: (GroupsAction) -> Unit,
) {
    if (!canLoadMore && status == LoadMoreStatus.Idle) return
    TextButton(
        onClick = {
            if (status == LoadMoreStatus.Failed) onAction(GroupsAction.RetryLoadMoreFriends)
            else onAction(GroupsAction.LoadMoreFriends)
        },
        enabled = status != LoadMoreStatus.Loading,
        modifier = Modifier.fillMaxWidth(),
    ) {
        when (status) {
            LoadMoreStatus.Loading -> CircularProgressIndicator(
                Modifier.size(MetoSpacing.lg + MetoSpacing.xxs),
                strokeWidth = MetoSpacing.xxs,
            )
            LoadMoreStatus.Failed -> Text(stringResource(Res.string.groups_action_load_more_friends))
            LoadMoreStatus.Idle -> Text(stringResource(Res.string.groups_action_load_more_friends))
        }
    }
}
