@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.createchat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.paging.LOAD_MORE_THRESHOLD
import com.metoly.metochat.core.ui.paging.LoadMoreFooter
import com.metoly.metochat.core.ui.paging.LoadMoreNearEnd
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.user.UserTilePlaceholder
import com.metoly.metochat.feature.contacts.impl.resources.Res
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_action_clear_search
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_action_search_more
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_empty
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_no_friends_title
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_no_results_hint
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_no_results_message
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_subtitle
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_title
import com.metoly.metochat.feature.contacts.impl.ui.component.ContactsSheetHeader
import com.metoly.metochat.feature.contacts.impl.ui.createchat.component.FriendOptionItem
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private const val PLACEHOLDER_COUNT = 5
private const val CONTENT_TYPE_SHEET_HEADER = "sheet_header"
private const val CONTENT_TYPE_SEARCH_FIELD = "search_field"
private const val CONTENT_TYPE_LIST_HEADER = "list_header"
private const val CONTENT_TYPE_PLACEHOLDER = "placeholder"
private const val CONTENT_TYPE_EMPTY = "empty"
private const val CONTENT_TYPE_FRIEND = "friend"
private const val CONTENT_TYPE_LOAD_MORE = "load_more"
private const val KEY_SHEET_HEADER = "create_chat_sheet_header"
private const val KEY_SEARCH_FIELD = "create_chat_search_field"
private const val KEY_LIST_HEADER = "create_chat_list_header"
private const val KEY_EMPTY = "create_chat_empty"
private const val KEY_LOAD_MORE = "load_more"

/**
 * The scrollable body of the new-chat sheet: the sheet header, search box, "Add a friend" tile,
 * section header, and the friend tiles (or empty/no-results states) all share one [LazyColumn] so
 * the header parts scroll out of the way when browsing a large friend list.
 */
@Composable
internal fun CreateChatContent(
    state: CreateChatUiState,
    listState: LazyListState,
    searchState: TextFieldState,
    onSearch: () -> Unit,
    onAddFriend: () -> Unit,
    onAction: (CreateChatAction) -> Unit,
    onClearSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LoadMoreNearEnd(
        listState = listState,
        canLoadMore = state.canLoadMore && !state.isLoading,
        status = state.loadMoreStatus,
        onLoadMore = { onAction(CreateChatAction.LoadMore) },
    )
    LaunchedEffect(state.friends.size, state.canLoadMore, state.loadMoreStatus, state.isLoading) {
        if (
            !state.isLoading &&
            state.canLoadMore &&
            state.loadMoreStatus == LoadMoreStatus.Idle &&
            state.friends.size < LOAD_MORE_THRESHOLD
        ) {
            onAction(CreateChatAction.LoadMore)
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(bottom = MetoSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        item(key = KEY_SHEET_HEADER, contentType = CONTENT_TYPE_SHEET_HEADER) {
            ContactsSheetHeader(
                title = stringResource(Res.string.create_chat_title),
                subtitle = stringResource(Res.string.create_chat_subtitle),
            )
        }
        // The device knowing friends is what keeps the search box: a search without matches must
        // not take away the way to change or clear the query.
        if (state.isLoading || state.hasFriends) {
            item(key = KEY_SEARCH_FIELD, contentType = CONTENT_TYPE_SEARCH_FIELD) {
                CreateChatSearchField(state = searchState, onSearch = onSearch)
            }
            item(key = KEY_LIST_HEADER, contentType = CONTENT_TYPE_LIST_HEADER) {
                CreateChatListHeader(state = state, onAddFriend = onAddFriend)
            }
        }
        createChatBodyItems(
            state = state,
            onAction = onAction,
            onClearSearch = onClearSearch,
        )
    }
}

private fun LazyListScope.createChatBodyItems(
    state: CreateChatUiState,
    onAction: (CreateChatAction) -> Unit,
    onClearSearch: () -> Unit,
) {
    when {
        state.isLoading -> {
            items(
                count = PLACEHOLDER_COUNT,
                key = { index -> "placeholder_$index" },
                contentType = { CONTENT_TYPE_PLACEHOLDER },
            ) {
                UserTilePlaceholder()
            }
        }
        !state.hasFriends -> {
            item(key = KEY_EMPTY, contentType = CONTENT_TYPE_EMPTY) {
                NoFriendsState(modifier = Modifier.padding(vertical = MetoSpacing.xl))
            }
        }
        state.friends.isEmpty() -> {
            item(key = KEY_EMPTY, contentType = CONTENT_TYPE_EMPTY) {
                NoMatchingFriends(
                    query = state.searchQuery,
                    canLoadMore = state.canLoadMore,
                    loadMoreStatus = state.loadMoreStatus,
                    onLoadMore = { onAction(CreateChatAction.LoadMore) },
                    onRetryLoadMore = { onAction(CreateChatAction.RetryLoadMore) },
                    onClearSearch = onClearSearch,
                    modifier = Modifier.padding(vertical = MetoSpacing.xl),
                )
            }
        }
        else -> {
            items(items = state.friends, key = { it.contact.id }, contentType = { CONTENT_TYPE_FRIEND }) { friend ->
                FriendOptionItem(
                    friend = friend,
                    selected = friend.contact.id == state.selectedFriendId,
                    onClick = { onAction(CreateChatAction.FriendClicked(friend.contact.id)) },
                    modifier = Modifier.animateItem(),
                    enabled = !state.isCreating,
                )
            }
            if (state.loadMoreStatus != LoadMoreStatus.Idle) {
                item(key = KEY_LOAD_MORE, contentType = CONTENT_TYPE_LOAD_MORE) {
                    LoadMoreFooter(
                        status = state.loadMoreStatus,
                        onRetry = { onAction(CreateChatAction.RetryLoadMore) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }
}

@Composable
private fun NoFriendsState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = MetoSpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm, Alignment.CenterVertically),
    ) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
            Box(modifier = Modifier.size(MetoSpacing.xxxl), contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(MetoIcons.PersonAdd),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(MetoSpacing.xl),
                )
            }
        }
        Text(
            text = stringResource(Res.string.create_chat_no_friends_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(Res.string.create_chat_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun NoMatchingFriends(
    query: String,
    canLoadMore: Boolean,
    loadMoreStatus: LoadMoreStatus,
    onLoadMore: () -> Unit,
    onRetryLoadMore: () -> Unit,
    onClearSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = MetoSpacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm, Alignment.CenterVertically),
    ) {
        Icon(
            painter = painterResource(MetoIcons.Search),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(MetoSpacing.xl),
        )
        Text(
            text = stringResource(Res.string.create_chat_no_results_message, query),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(Res.string.create_chat_no_results_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (loadMoreStatus != LoadMoreStatus.Idle) {
            LoadMoreFooter(status = loadMoreStatus, onRetry = onRetryLoadMore)
        } else if (canLoadMore) {
            TextButton(onClick = onLoadMore) {
                Text(stringResource(Res.string.create_chat_action_search_more))
            }
        }
        TextButton(onClick = onClearSearch) {
            Text(stringResource(Res.string.create_chat_action_clear_search))
        }
    }
}
