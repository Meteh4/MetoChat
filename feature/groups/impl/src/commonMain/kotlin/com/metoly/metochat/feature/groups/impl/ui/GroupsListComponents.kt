package com.metoly.metochat.feature.groups.impl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoDropdownMenu
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.paging.LoadMoreFooter
import com.metoly.metochat.core.ui.paging.LoadMoreNearEnd
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.user.UserListItemPlaceholder
import com.metoly.metochat.feature.groups.impl.resources.Res
import com.metoly.metochat.feature.groups.impl.resources.groups_create_group
import com.metoly.metochat.feature.groups.impl.resources.groups_empty_body
import com.metoly.metochat.feature.groups.impl.resources.groups_empty_title
import com.metoly.metochat.feature.groups.impl.resources.groups_group_menu
import com.metoly.metochat.feature.groups.impl.resources.groups_group_untitled
import com.metoly.metochat.feature.groups.impl.resources.groups_manage_group
import com.metoly.metochat.feature.groups.impl.resources.groups_member_count_many
import com.metoly.metochat.feature.groups.impl.resources.groups_member_count_one
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private const val PLACEHOLDER_COUNT = 5
private const val CONTENT_TYPE_PLACEHOLDER = "placeholder"
private const val CONTENT_TYPE_GROUP = "group"
private const val CONTENT_TYPE_LOAD_MORE = "load_more"
private const val KEY_LOAD_MORE = "load_more"

@Composable
internal fun GroupList(
    state: GroupsUiState,
    contentPadding: PaddingValues,
    onOpenChat: (conversationId: String) -> Unit,
    onAction: (GroupsAction) -> Unit,
) {
    val listState = rememberLazyListState()
    LoadMoreNearEnd(
        listState = listState,
        canLoadMore = state.canLoadMore && !state.isLoading,
        status = state.loadMoreStatus,
        onLoadMore = { onAction(GroupsAction.LoadMoreGroups) },
    )
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        if (state.isLoading) {
            items(count = PLACEHOLDER_COUNT, contentType = { CONTENT_TYPE_PLACEHOLDER }) {
                UserListItemPlaceholder(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.large)
                        .background(MaterialTheme.colorScheme.surfaceContainerLow),
                )
            }
        } else if (state.groups.isEmpty()) {
            item(key = "empty") {
                EmptyGroups(
                    onCreate = { onAction(GroupsAction.CreateClicked) },
                    modifier = Modifier.fillParentMaxSize(),
                )
            }
        } else {
            items(state.groups, key = GroupRowUi::id, contentType = { CONTENT_TYPE_GROUP }) { group ->
                GroupRow(
                    group = group,
                    onClick = { onOpenChat(group.id) },
                    onManage = { onAction(GroupsAction.ManageClicked(group.id)) },
                    modifier = Modifier.animateItem(),
                )
            }
            if (state.loadMoreStatus != LoadMoreStatus.Idle) {
                item(key = KEY_LOAD_MORE, contentType = CONTENT_TYPE_LOAD_MORE) {
                    LoadMoreFooter(
                        status = state.loadMoreStatus,
                        onRetry = { onAction(GroupsAction.RetryLoadMoreGroups) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyGroups(onCreate: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.widthIn(max = MetoSpacing.formMaxWidth),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            painter = painterResource(MetoIcons.Groups),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(56.dp),
        )
        Spacer(Modifier.height(MetoSpacing.lg))
        Text(
            text = stringResource(Res.string.groups_empty_title),
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(MetoSpacing.xs))
        Text(
            text = stringResource(Res.string.groups_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(MetoSpacing.lg))
        Button(onClick = onCreate) { Text(stringResource(Res.string.groups_create_group)) }
    }
}

@Composable
private fun GroupRow(
    group: GroupRowUi,
    onClick: () -> Unit,
    onManage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isMenuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .clickable(onClick = onClick)
            .padding(start = MetoSpacing.md, end = MetoSpacing.xs, top = MetoSpacing.sm, bottom = MetoSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
    ) {
        Box(
            modifier = Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(MetoIcons.Groups),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(26.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = group.title.ifBlank { stringResource(Res.string.groups_group_untitled) },
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (group.memberCount == 1) {
                    stringResource(Res.string.groups_member_count_one)
                } else {
                    stringResource(Res.string.groups_member_count_many, group.memberCount)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (group.unreadCount > 0) {
            Badge {
                Text(if (group.unreadCount > 99) "99+" else group.unreadCount.toString())
            }
        }
        Box {
            IconButton(onClick = { isMenuOpen = true }) {
                Icon(
                    painter = painterResource(MetoIcons.MoreVert),
                    contentDescription = stringResource(Res.string.groups_group_menu),
                )
            }
            MetoDropdownMenu(expanded = isMenuOpen, onDismissRequest = { isMenuOpen = false }) {
                item(Res.string.groups_manage_group, icon = MetoIcons.Groups, onClick = onManage)
            }
        }
    }
}
