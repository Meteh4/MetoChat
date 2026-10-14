package com.metoly.metochat.feature.groups.impl.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import com.metoly.metochat.core.designsystem.component.MetoCheckbox
import com.metoly.metochat.core.designsystem.component.MetoDropdownMenu
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.conversation.ConversationRole
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.ui.avatar.MetoAvatar
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.feature.groups.impl.resources.Res
import com.metoly.metochat.feature.groups.impl.resources.groups_action_load_more_friends
import com.metoly.metochat.feature.groups.impl.resources.groups_action_make_admin
import com.metoly.metochat.feature.groups.impl.resources.groups_action_make_member
import com.metoly.metochat.feature.groups.impl.resources.groups_action_remove_member
import com.metoly.metochat.feature.groups.impl.resources.groups_group_menu
import com.metoly.metochat.feature.groups.impl.resources.groups_role_admin
import com.metoly.metochat.feature.groups.impl.resources.groups_role_member
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun GroupPhotoAvatar(
    photoPath: String?,
    size: Dp,
    contentDescription: String? = null,
) {
    MetoAvatar(
        imageUrl = null,
        imageSource = photoPath?.let(MediaSource::Remote),
        contentDescription = contentDescription,
        size = size,
        placeholderPainter = painterResource(MetoIcons.Groups),
    )
}

@Composable
internal fun GroupFriendSelectionRow(
    friend: GroupFriendUi,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = MetoSpacing.xs, vertical = MetoSpacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        MetoAvatar(
            imageUrl = friend.avatarUrl,
            contentDescription = null,
            size = MetoSpacing.touchTarget,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                friend.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                friend.handle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        MetoCheckbox(checked = selected, onCheckedChange = { onClick() }, enabled = enabled)
    }
}

@Composable
internal fun GroupMemberRow(
    member: GroupMemberUi,
    canManage: Boolean,
    enabled: Boolean,
    onRoleChange: (ConversationRole) -> Unit,
    onRemove: () -> Unit,
) {
    var isMenuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = MetoSpacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        MetoAvatar(imageUrl = member.avatarUrl, contentDescription = null, size = MetoSpacing.touchTarget)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                member.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                member.handle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = stringResource(
                if (member.role == ConversationRole.Admin) {
                    Res.string.groups_role_admin
                } else {
                    Res.string.groups_role_member
                },
            ),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (canManage) {
            Box {
                IconButton(onClick = { isMenuOpen = true }, enabled = enabled) {
                    Icon(
                        painter = painterResource(MetoIcons.MoreVert),
                        contentDescription = stringResource(Res.string.groups_group_menu),
                    )
                }
                MetoDropdownMenu(expanded = isMenuOpen, onDismissRequest = { isMenuOpen = false }) {
                    if (member.role == ConversationRole.Member) {
                        item(Res.string.groups_action_make_admin, onClick = { onRoleChange(ConversationRole.Admin) })
                        item(
                            Res.string.groups_action_remove_member,
                            icon = MetoIcons.Delete,
                            isDestructive = true,
                            onClick = onRemove,
                        )
                    } else {
                        item(Res.string.groups_action_make_member, onClick = { onRoleChange(ConversationRole.Member) })
                    }
                }
            }
        }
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
