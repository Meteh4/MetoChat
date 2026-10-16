package com.metoly.metochat.feature.groups.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.paging.LOAD_MORE_THRESHOLD
import com.metoly.metochat.core.ui.paging.LoadMoreFooter
import com.metoly.metochat.core.ui.paging.LoadMoreNearEnd
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.user.UserTilePlaceholder
import com.metoly.metochat.feature.groups.impl.resources.Res
import com.metoly.metochat.feature.groups.impl.resources.groups_search_no_results
import kotlinx.collections.immutable.ImmutableList
import org.jetbrains.compose.resources.stringResource

private const val CONTENT_TYPE_PLACEHOLDER = "friend_placeholder"
private const val CONTENT_TYPE_EMPTY = "friend_empty"
private const val CONTENT_TYPE_FRIEND = "friend"
private const val CONTENT_TYPE_LOAD_MORE = "load_more"
private const val KEY_EMPTY = "empty_friends"
private const val KEY_LOAD_MORE = "load_more_friends"

/** How many empty tiles stand in for the first page while it loads. */
private const val PLACEHOLDER_COUNT = 5

/**
 * Attaches automatic keyset pagination to [listState] for a group sheet's friend list:
 * requests the next page when the user scrolls within [LOAD_MORE_THRESHOLD] rows of the end,
 * and also prefetches automatically when the visible list has fewer than [LOAD_MORE_THRESHOLD]
 * items (for example when existing group members filter out most of the first page).
 */
@Composable
internal fun GroupFriendPickerEffects(
    listState: LazyListState,
    friendsCount: Int,
    isLoading: Boolean,
    canLoadMore: Boolean,
    loadMoreStatus: LoadMoreStatus,
    onAction: (GroupsAction) -> Unit,
) {
    LoadMoreNearEnd(
        listState = listState,
        canLoadMore = canLoadMore && !isLoading,
        status = loadMoreStatus,
        onLoadMore = { onAction(GroupsAction.LoadMoreFriends) },
    )
    LaunchedEffect(friendsCount, canLoadMore, loadMoreStatus, isLoading) {
        if (!isLoading && canLoadMore && loadMoreStatus == LoadMoreStatus.Idle && friendsCount < LOAD_MORE_THRESHOLD) {
            onAction(GroupsAction.LoadMoreFriends)
        }
    }
}

/**
 * Adds the friend-picker rows (placeholders while loading, an empty/no-results message, or the
 * selectable friend tiles with their pagination footer) directly into a parent [LazyColumn] so an
 * entire bottom sheet can scroll as one unified list.
 */
internal fun LazyListScope.groupFriendPickerItems(
    friends: ImmutableList<GroupFriendUi>,
    selectedFriendIds: Set<String>,
    isLoading: Boolean,
    enabled: Boolean,
    query: String,
    emptyText: String,
    canLoadMore: Boolean,
    loadMoreStatus: LoadMoreStatus,
    onToggle: (String) -> Unit,
    onAction: (GroupsAction) -> Unit,
) {
    when {
        isLoading && friends.isEmpty() -> {
            items(
                count = PLACEHOLDER_COUNT,
                key = { index -> "friend_placeholder_$index" },
                contentType = { CONTENT_TYPE_PLACEHOLDER },
            ) {
                UserTilePlaceholder()
            }
        }

        friends.isEmpty() -> {
            item(key = KEY_EMPTY, contentType = CONTENT_TYPE_EMPTY) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.xl),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm, Alignment.CenterVertically),
                ) {
                    Text(
                        text = if (query.isBlank()) emptyText else stringResource(Res.string.groups_search_no_results),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    FriendLoadMore(canLoadMore, loadMoreStatus, onAction)
                }
            }
        }

        else -> {
            items(items = friends, key = GroupFriendUi::id, contentType = { CONTENT_TYPE_FRIEND }) { friend ->
                GroupFriendSelectionRow(
                    friend = friend,
                    selected = friend.id in selectedFriendIds,
                    enabled = enabled,
                    onClick = { onToggle(friend.id) },
                )
            }
            if (loadMoreStatus != LoadMoreStatus.Idle) {
                item(key = KEY_LOAD_MORE, contentType = CONTENT_TYPE_LOAD_MORE) {
                    LoadMoreFooter(
                        status = loadMoreStatus,
                        onRetry = { onAction(GroupsAction.RetryLoadMoreFriends) },
                    )
                }
            } else if (canLoadMore) {
                item(key = KEY_LOAD_MORE, contentType = CONTENT_TYPE_LOAD_MORE) {
                    FriendLoadMore(canLoadMore, loadMoreStatus, onAction)
                }
            }
        }
    }
}

/**
 * Standalone scrollable friend picker list, delegating to [groupFriendPickerItems] and
 * [GroupFriendPickerEffects].
 */
@Composable
internal fun GroupFriendPicker(
    friends: ImmutableList<GroupFriendUi>,
    selectedFriendIds: Set<String>,
    isLoading: Boolean,
    enabled: Boolean,
    query: String,
    emptyText: String,
    canLoadMore: Boolean,
    loadMoreStatus: LoadMoreStatus,
    onToggle: (String) -> Unit,
    onAction: (GroupsAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    GroupFriendPickerEffects(
        listState = listState,
        friendsCount = friends.size,
        isLoading = isLoading,
        canLoadMore = canLoadMore,
        loadMoreStatus = loadMoreStatus,
        onAction = onAction,
    )
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        state = listState,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        groupFriendPickerItems(
            friends = friends,
            selectedFriendIds = selectedFriendIds,
            isLoading = isLoading,
            enabled = enabled,
            query = query,
            emptyText = emptyText,
            canLoadMore = canLoadMore,
            loadMoreStatus = loadMoreStatus,
            onToggle = onToggle,
            onAction = onAction,
        )
    }
}
