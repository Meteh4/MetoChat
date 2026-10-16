package com.metoly.metochat.feature.contacts.impl.ui.createchat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import com.metoly.metochat.core.designsystem.component.MetoEmptyState
import com.metoly.metochat.core.designsystem.component.MetoRadioButton
import com.metoly.metochat.core.designsystem.component.MetoSecondaryButton
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.paging.LOAD_MORE_THRESHOLD
import com.metoly.metochat.core.ui.paging.LoadMoreFooter
import com.metoly.metochat.core.ui.paging.LoadMoreNearEnd
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.user.UserTile
import com.metoly.metochat.core.ui.user.UserTilePlaceholder
import com.metoly.metochat.feature.contacts.impl.resources.Res
import com.metoly.metochat.feature.contacts.impl.resources.contacts_add_friend_title
import com.metoly.metochat.feature.contacts.impl.resources.contacts_create_chat_empty_subtitle
import com.metoly.metochat.feature.contacts.impl.resources.contacts_create_chat_empty_title
import com.metoly.metochat.feature.contacts.impl.resources.contacts_create_chat_subtitle
import com.metoly.metochat.feature.contacts.impl.resources.contacts_create_chat_title
import com.metoly.metochat.feature.contacts.impl.resources.contacts_search_no_results_subtitle
import com.metoly.metochat.feature.contacts.impl.resources.contacts_search_no_results_title
import com.metoly.metochat.feature.contacts.impl.ui.component.ContactsSheetHeader
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * The scrollable body of the new-chat sheet: the sheet header, search field, "Add a friend"
 * disclosure tile, section header, and the selectable friend list all share one [LazyColumn] so
 * the header elements scroll out of the way when browsing a large friend list.
 */
@Composable
internal fun CreateChatContent(
    state: CreateChatUiState,
    listState: LazyListState,
    searchFieldState: TextFieldState,
    onAction: (CreateChatAction) -> Unit,
    onAddFriendClick: () -> Unit,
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
                title = stringResource(Res.string.contacts_create_chat_title),
                subtitle = stringResource(Res.string.contacts_create_chat_subtitle),
            )
        }
        if (state.hasFriends || state.isLoading) {
            item(key = KEY_SEARCH_FIELD, contentType = CONTENT_TYPE_SEARCH_FIELD) {
                CreateChatSearchField(
                    state = searchFieldState,
                    enabled = !state.isCreating,
                )
            }
        }
        if (state.hasFriends && !state.isLoading) {
            item(key = KEY_LIST_HEADER, contentType = CONTENT_TYPE_LIST_HEADER) {
                CreateChatListHeader(
                    state = state,
                    onAddFriendClick = onAddFriendClick,
                )
            }
        }
        createChatFriendItems(
            state = state,
            onAction = onAction,
            onAddFriendClick = onAddFriendClick,
        )
    }
}

private fun LazyListScope.createChatFriendItems(
    state: CreateChatUiState,
    onAction: (CreateChatAction) -> Unit,
    onAddFriendClick: () -> Unit,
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
        state.friends.isEmpty() && state.hasFriends -> {
            item(key = KEY_NO_SEARCH_RESULTS, contentType = CONTENT_TYPE_EMPTY) {
                MetoEmptyState(
                    title = stringResource(Res.string.contacts_search_no_results_title),
                    subtitle = stringResource(Res.string.contacts_search_no_results_subtitle),
                    icon = MetoIcons.Search,
                    modifier = Modifier.fillMaxWidth().padding(vertical = MetoSpacing.lg),
                )
            }
        }
        state.friends.isEmpty() -> {
            item(key = KEY_NO_FRIENDS, contentType = CONTENT_TYPE_EMPTY) {
                CreateChatNoFriendsState(
                    onAddFriendClick = onAddFriendClick,
                    modifier = Modifier.fillMaxWidth().padding(vertical = MetoSpacing.lg),
                )
            }
        }
        else -> {
            items(
                items = state.friends,
                key = { it.contact.id },
                contentType = { CONTENT_TYPE_FRIEND },
            ) { option ->
                val isSelected = option.contact.id == state.selectedFriendId
                FriendOptionItem(
                    option = option,
                    isSelected = isSelected,
                    enabled = !state.isCreating,
                    onClick = { onAction(CreateChatAction.FriendClicked(option.contact.id)) },
                )
            }
            if (state.loadMoreStatus != LoadMoreStatus.Idle) {
                item(key = KEY_LOAD_MORE, contentType = CONTENT_TYPE_LOAD_MORE) {
                    LoadMoreFooter(
                        status = state.loadMoreStatus,
                        onRetry = { onAction(CreateChatAction.RetryLoadMore) },
                    )
                }
            }
        }
    }
}

@Composable
private fun CreateChatNoFriendsState(
    onAddFriendClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    MetoEmptyState(
        title = stringResource(Res.string.contacts_create_chat_empty_title),
        subtitle = stringResource(Res.string.contacts_create_chat_empty_subtitle),
        icon = MetoIcons.People,
        modifier = modifier,
        action = {
            MetoSecondaryButton(
                text = stringResource(Res.string.contacts_add_friend_title),
                onClick = onAddFriendClick,
                fillMaxWidth = false,
                icon = {
                    Icon(
                        painter = painterResource(MetoIcons.PersonAdd),
                        contentDescription = null,
                    )
                },
            )
        },
    )
}

@Composable
private fun FriendOptionItem(
    option: FriendOptionUi,
    isSelected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberMetoHaptics()
    val contact = option.contact
    UserTile(
        title = contact.displayName,
        avatarUrl = contact.avatarUrl,
        modifier = modifier,
        supportingText = contact.nickname,
        isOnline = option.isOnline,
        onClick = {
            haptics.toggled(!isSelected)
            onClick()
        },
        enabled = enabled,
        selected = isSelected,
        role = Role.RadioButton,
        trailing = {
            // The tile owns the toggle; the button only shows it.
            MetoRadioButton(
                selected = isSelected,
                onClick = null,
                enabled = enabled,
            )
        },
    )
}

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
private const val KEY_NO_SEARCH_RESULTS = "no_search_results"
private const val KEY_NO_FRIENDS = "no_friends"
private const val KEY_LOAD_MORE = "load_more"
