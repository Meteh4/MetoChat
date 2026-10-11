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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.paging.LoadMoreFooter
import com.metoly.metochat.core.ui.paging.LoadMoreNearEnd
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.user.UserListItemPlaceholder
import com.metoly.metochat.feature.groups.impl.resources.Res
import com.metoly.metochat.feature.groups.impl.resources.groups_banner_manage_hint
import com.metoly.metochat.feature.groups.impl.resources.groups_create_group
import com.metoly.metochat.feature.groups.impl.resources.groups_empty_body
import com.metoly.metochat.feature.groups.impl.resources.groups_empty_title
import com.metoly.metochat.feature.groups.impl.resources.groups_group_untitled
import com.metoly.metochat.feature.groups.impl.resources.groups_manage_group
import com.metoly.metochat.feature.groups.impl.resources.groups_member_count_many
import com.metoly.metochat.feature.groups.impl.resources.groups_member_count_one
import com.metoly.metochat.feature.groups.impl.resources.groups_unread_badge_overflow
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private const val PLACEHOLDER_COUNT = 5
private const val CONTENT_TYPE_PLACEHOLDER = "placeholder"
private const val CONTENT_TYPE_GROUP = "group"
private const val CONTENT_TYPE_LOAD_MORE = "load_more"
private const val KEY_LOAD_MORE = "load_more"

private val GroupBannerHeight = MetoSpacing.xxxl * 2f + MetoSpacing.sm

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
            modifier = Modifier.size(MetoSpacing.xxxl + MetoSpacing.sm),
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
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column {
            GroupBanner(group = group, onClick = onManage)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .clickable(onClick = onClick)
                    .padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.md),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
            ) {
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
                        Text(
                            if (group.unreadCount > 99) {
                                stringResource(Res.string.groups_unread_badge_overflow)
                            } else {
                                group.unreadCount.toString()
                            },
                        )
                    }
                }
                Icon(
                    painter = painterResource(MetoIcons.ChatBubble),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(MetoSpacing.lg),
                )
            }
        }
    }
}

/** Theme-derived group cover; group metadata does not currently include an uploaded banner image. */
@Composable
private fun GroupBanner(group: GroupRowUi, onClick: () -> Unit) {
    val colorScheme = MaterialTheme.colorScheme
    val paletteIndex = group.id.hashCode().ushr(1) % 3
    val startColor: Color
    val endColor: Color
    when (paletteIndex) {
        0 -> {
            startColor = colorScheme.primaryContainer
            endColor = colorScheme.tertiaryContainer
        }
        1 -> {
            startColor = colorScheme.secondaryContainer
            endColor = colorScheme.primaryContainer
        }
        else -> {
            startColor = colorScheme.tertiaryContainer
            endColor = colorScheme.secondaryContainer
        }
    }
    val bannerDescription = stringResource(Res.string.groups_manage_group)
    val foreground = colorScheme.onSurface

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(GroupBannerHeight)
            .clip(MaterialTheme.shapes.large)
            .background(Brush.linearGradient(listOf(startColor, endColor)))
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = bannerDescription
                role = Role.Button
            },
    ) {
        Icon(
            painter = painterResource(MetoIcons.Groups),
            contentDescription = null,
            tint = foreground.copy(alpha = BANNER_ART_ALPHA),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = MetoSpacing.xxl)
                .size(MetoSpacing.xxxl + MetoSpacing.xl),
        )
        Row(
            modifier = Modifier.align(Alignment.BottomStart).padding(MetoSpacing.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            Surface(
                shape = CircleShape,
                color = foreground.copy(alpha = BANNER_ICON_BACKGROUND_ALPHA),
            ) {
                Box(modifier = Modifier.size(MetoSpacing.xxl), contentAlignment = Alignment.Center) {
                    Icon(
                        painter = painterResource(MetoIcons.Edit),
                        contentDescription = null,
                        tint = foreground,
                        modifier = Modifier.size(MetoSpacing.lg),
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs)) {
                Text(
                    text = bannerDescription,
                    style = MaterialTheme.typography.labelLarge,
                    color = foreground,
                )
                Text(
                    text = stringResource(Res.string.groups_banner_manage_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = foreground.copy(alpha = BANNER_HINT_ALPHA),
                )
            }
        }
    }
}

private const val BANNER_ART_ALPHA = 0.12f
private const val BANNER_ICON_BACKGROUND_ALPHA = 0.16f
private const val BANNER_HINT_ALPHA = 0.78f
