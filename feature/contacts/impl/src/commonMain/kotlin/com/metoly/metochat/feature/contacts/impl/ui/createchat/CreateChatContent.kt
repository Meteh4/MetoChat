@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.createchat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import com.metoly.metochat.core.designsystem.component.MetoEmptyState
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.component.MetoSecondaryButton
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.designsystem.keyboard.dismissKeyboardOnDrag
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
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_search_section_title
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_section_friends
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_section_results
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_subtitle
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_title
import com.metoly.metochat.feature.contacts.impl.ui.component.ContactsSectionHeader
import com.metoly.metochat.feature.contacts.impl.ui.component.ContactsSheetIntro
import com.metoly.metochat.feature.contacts.impl.ui.createchat.component.FriendOptionItem
import org.jetbrains.compose.resources.stringResource

private const val PLACEHOLDER_COUNT = 5
private const val CONTENT_TYPE_INTRO = "intro"
private const val CONTENT_TYPE_CAPTION = "caption"
private const val CONTENT_TYPE_SEARCH_FIELD = "search_field"
private const val CONTENT_TYPE_ACTION = "action"
private const val CONTENT_TYPE_PLACEHOLDER = "placeholder"
private const val CONTENT_TYPE_EMPTY = "empty"
private const val CONTENT_TYPE_FRIEND = "friend"
private const val CONTENT_TYPE_LOAD_MORE = "load_more"
private const val KEY_INTRO = "create_chat_intro"
private const val KEY_SEARCH_CAPTION = "create_chat_search_caption"
private const val KEY_SEARCH_FIELD = "create_chat_search_field"
private const val KEY_ADD_FRIEND = "create_chat_add_friend"
private const val KEY_FRIENDS_CAPTION = "create_chat_friends_caption"
private const val KEY_EMPTY = "create_chat_empty"
private const val KEY_LOAD_MORE = "load_more"

/**
 * The scrollable body of New chat follows Add friend's cadence: an icon-led introduction,
 * search caption and glass field, an optional Add friend tile, then a counted friends section.
 * All items share one [LazyColumn] so none of the chrome crowds a longer friend list.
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

    // Dragging the friends puts the search keyboard away (iOS, the platform's own gesture).
    LazyColumn(
        modifier = modifier.fillMaxSize().dismissKeyboardOnDrag(),
        state = listState,
        contentPadding = PaddingValues(bottom = MetoSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        item(key = KEY_INTRO, contentType = CONTENT_TYPE_INTRO) {
            ContactsSheetIntro(
                icon = MetoIcons.ChatBubble,
                title = stringResource(Res.string.create_chat_title),
                subtitle = stringResource(Res.string.create_chat_subtitle),
            )
        }
        // Keep search when a query has no matches; only a genuinely friendless account can skip it.
        if (state.isLoading || state.hasFriends) {
            item(key = KEY_SEARCH_CAPTION, contentType = CONTENT_TYPE_CAPTION) {
                ContactsSectionHeader(stringResource(Res.string.create_chat_search_section_title))
            }
            item(key = KEY_SEARCH_FIELD, contentType = CONTENT_TYPE_SEARCH_FIELD) {
                MetoGlassSurface(modifier = Modifier.fillMaxWidth()) {
                    CreateChatSearchField(
                        state = searchState,
                        onSearch = onSearch,
                        modifier = Modifier.padding(MetoSpacing.lg),
                    )
                }
            }
            if (state.searchQuery.isBlank()) {
                item(key = KEY_ADD_FRIEND, contentType = CONTENT_TYPE_ACTION) {
                    CreateChatAddFriendRow(isCreating = state.isCreating, onAddFriend = onAddFriend)
                }
            }
            item(key = KEY_FRIENDS_CAPTION, contentType = CONTENT_TYPE_CAPTION) {
                ContactsSectionHeader(
                    title = stringResource(
                        if (state.searchQuery.isBlank()) Res.string.create_chat_section_friends
                        else Res.string.create_chat_section_results,
                    ),
                    count = state.friends.size.takeUnless { state.isLoading },
                )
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
    MetoGlassSurface(modifier = modifier.fillMaxWidth()) {
        MetoEmptyState(
            icon = MetoIcons.PersonAdd,
            title = stringResource(Res.string.create_chat_no_friends_title),
            body = stringResource(Res.string.create_chat_empty),
            modifier = Modifier.fillMaxWidth().padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.xl),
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
    MetoGlassSurface(modifier = modifier.fillMaxWidth()) {
        MetoEmptyState(
            icon = MetoIcons.Search,
            title = stringResource(Res.string.create_chat_no_results_message, query),
            body = stringResource(Res.string.create_chat_no_results_hint),
            modifier = Modifier.fillMaxWidth().padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.xl),
            action = {
                Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
                    if (loadMoreStatus != LoadMoreStatus.Idle) {
                        LoadMoreFooter(status = loadMoreStatus, onRetry = onRetryLoadMore)
                    } else if (canLoadMore) {
                        MetoSecondaryButton(text = stringResource(Res.string.create_chat_action_search_more), onClick = onLoadMore)
                    }
                    MetoSecondaryButton(text = stringResource(Res.string.create_chat_action_clear_search), onClick = onClearSearch)
                }
            },
        )
    }
}
