package com.metoly.metochat.feature.contacts.impl.ui.createchat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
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
import com.metoly.metochat.feature.contacts.impl.ui.createchat.component.FriendOptionItem
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private const val PLACEHOLDER_COUNT = 5
private const val CONTENT_TYPE_PLACEHOLDER = "placeholder"
private const val CONTENT_TYPE_FRIEND = "friend"
private const val CONTENT_TYPE_LOAD_MORE = "load_more"
private const val KEY_LOAD_MORE = "load_more"

/**
 * The middle of the new-chat sheet: the friend tiles (empty ones while the first page loads) or,
 * in their place, the word that there are no friends yet or none matching the search. The list
 * stays composed under the empty states so its scroll position survives a search that finds nobody.
 */
@Composable
internal fun CreateChatContent(
    state: CreateChatUiState,
    listState: LazyListState,
    onAction: (CreateChatAction) -> Unit,
    onClearSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val mode = when {
        state.isLoading -> CreateChatContentMode.Loading
        !state.hasFriends -> CreateChatContentMode.NoFriends
        state.friends.isEmpty() -> CreateChatContentMode.NoResults
        else -> CreateChatContentMode.Friends
    }
    val motion = MaterialTheme.motionScheme
    Box(modifier = modifier) {
        AnimatedVisibility(
            visible = mode == CreateChatContentMode.Loading || mode == CreateChatContentMode.Friends,
            modifier = Modifier.fillMaxSize(),
            enter = fadeIn(motion.fastEffectsSpec()),
            exit = fadeOut(motion.fastEffectsSpec()),
        ) {
            FriendList(state = state, listState = listState, onAction = onAction)
        }
        AnimatedVisibility(
            visible = mode == CreateChatContentMode.NoFriends || mode == CreateChatContentMode.NoResults,
            modifier = Modifier.fillMaxSize(),
            enter = fadeIn(motion.fastEffectsSpec()),
            exit = fadeOut(motion.fastEffectsSpec()),
        ) {
            AnimatedContent(
                targetState = mode,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = { fadeIn(motion.fastEffectsSpec()).togetherWith(fadeOut(motion.fastEffectsSpec())) },
                label = "createChatEmptyContent",
            ) { shown ->
                when (shown) {
                    CreateChatContentMode.NoFriends -> NoFriendsState()
                    CreateChatContentMode.NoResults -> NoMatchingFriends(
                        query = state.searchQuery,
                        canLoadMore = state.canLoadMore,
                        loadMoreStatus = state.loadMoreStatus,
                        onLoadMore = { onAction(CreateChatAction.LoadMore) },
                        onRetryLoadMore = { onAction(CreateChatAction.RetryLoadMore) },
                        onClearSearch = onClearSearch,
                    )
                    else -> Box(Modifier.fillMaxSize())
                }
            }
        }
    }
}

@Composable
private fun FriendList(
    state: CreateChatUiState,
    listState: LazyListState,
    onAction: (CreateChatAction) -> Unit,
) {
    LoadMoreNearEnd(
        listState = listState,
        canLoadMore = state.canLoadMore && !state.isLoading,
        status = state.loadMoreStatus,
        onLoadMore = { onAction(CreateChatAction.LoadMore) },
    )
    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        state = listState,
        contentPadding = PaddingValues(bottom = MetoSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        if (state.isLoading) {
            items(
                count = PLACEHOLDER_COUNT,
                key = { index -> "placeholder_$index" },
                contentType = { CONTENT_TYPE_PLACEHOLDER },
            ) {
                UserTilePlaceholder()
            }
        } else {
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
        modifier = modifier.fillMaxSize().padding(horizontal = MetoSpacing.xl),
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
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = MetoSpacing.lg),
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

private enum class CreateChatContentMode {
    Loading,
    NoFriends,
    NoResults,
    Friends,
}
