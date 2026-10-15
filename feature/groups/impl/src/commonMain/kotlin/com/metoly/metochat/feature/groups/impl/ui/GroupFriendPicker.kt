package com.metoly.metochat.feature.groups.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.paging.LoadMoreFooter
import com.metoly.metochat.core.ui.paging.LoadMoreNearEnd
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.user.UserTilePlaceholder
import com.metoly.metochat.feature.groups.impl.resources.Res
import com.metoly.metochat.feature.groups.impl.resources.groups_search_no_results
import kotlinx.collections.immutable.ImmutableList
import org.jetbrains.compose.resources.stringResource

private const val CONTENT_TYPE_FRIEND = "friend"
private const val CONTENT_TYPE_LOAD_MORE = "load_more"
private const val KEY_LOAD_MORE = "load_more_friends"

/** How many empty tiles stand in for the first page while it loads. */
private const val PLACEHOLDER_COUNT = 4

/**
 * The friends a group dialog picks from — the same list under "create a group" and "add members":
 * empty tiles while the first page loads, a message when there is nobody (or nobody matching
 * [query]), otherwise the check-box tiles with their pager. Each tile toggles its friend through
 * [onToggle]; the pager's actions go through [onAction].
 *
 * @param emptyText What to say when there are no friends at all; a search that matches nobody has
 * its own message.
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
    when {
        isLoading && friends.isEmpty() -> Column(
            modifier = modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            repeat(PLACEHOLDER_COUNT) { UserTilePlaceholder() }
        }

        // Nothing to list: with a query running it means the search found nobody, without one it
        // means there are no friends (left) to pick.
        friends.isEmpty() -> Column(
            modifier = modifier.fillMaxSize().padding(horizontal = MetoSpacing.lg),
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

        else -> {
            val listState = rememberLazyListState()
            LoadMoreNearEnd(
                listState = listState,
                canLoadMore = canLoadMore,
                status = loadMoreStatus,
                onLoadMore = { onAction(GroupsAction.LoadMoreFriends) },
            )
            LazyColumn(
                modifier = modifier.fillMaxSize(),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            ) {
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
}
