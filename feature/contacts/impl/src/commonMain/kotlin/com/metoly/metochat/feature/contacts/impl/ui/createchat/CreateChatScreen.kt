package com.metoly.metochat.feature.contacts.impl.ui.createchat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoTextField
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.avatar.MetoAvatar
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.core.ui.paging.LoadMoreFooter
import com.metoly.metochat.core.ui.paging.LoadMoreNearEnd
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.user.MetoUserSearch
import com.metoly.metochat.core.ui.user.UserListItemPlaceholder
import com.metoly.metochat.feature.contacts.impl.resources.Res
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_action_add_friend
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_action_clear_search
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_action_create
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_action_search_more
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_action_select_friend
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_clear_selection
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_empty
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_no_friends_title
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_no_results_hint
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_no_results_message
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_search
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_search_clear
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_section_friends
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_section_results
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_selected
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_subtitle
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_title
import com.metoly.metochat.feature.contacts.impl.ui.component.ContactsSheetLayout
import com.metoly.metochat.feature.contacts.impl.ui.createchat.component.FriendOptionItem
import com.metoly.metochat.feature.contacts.impl.ui.message.message
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

private const val PLACEHOLDER_COUNT = 5
private const val CONTENT_TYPE_PLACEHOLDER = "placeholder"
private const val CONTENT_TYPE_FRIEND = "friend"
private const val CONTENT_TYPE_LOAD_MORE = "load_more"
private const val KEY_LOAD_MORE = "load_more"

@Composable
internal fun CreateChatDestination(
    onChatCreated: (conversationId: String) -> Unit,
    onAddFriend: () -> Unit,
    viewModel: CreateChatViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val toastState = rememberMetoToastState()
    val scope = rememberCoroutineScope()

    ObserveAsEvents(viewModel.effects) { effect ->
        when (effect) {
            // Straight into the new (or existing) chat: what the user picked a friend for.
            is CreateChatEffect.ChatCreated -> onChatCreated(effect.conversationId)
            is CreateChatEffect.ShowFriendsError ->
                scope.launch { toastState.show(getString(effect.error.message()), MetoToastKind.Error) }
            is CreateChatEffect.ShowCreateError ->
                scope.launch { toastState.show(getString(effect.error.message()), MetoToastKind.Error) }
        }
    }

    CreateChatScreen(
        state = state,
        toastState = toastState,
        onAction = viewModel::onAction,
        onAddFriend = onAddFriend,
    )
}

/** Bottom sheet: find a friend, then start or reopen a direct chat. */
@OptIn(FlowPreview::class)
@Composable
internal fun CreateChatScreen(
    state: CreateChatUiState,
    toastState: MetoToastState,
    onAction: (CreateChatAction) -> Unit,
    onAddFriend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val searchState = rememberTextFieldState()
    val searchQuery = state.searchQuery
    val selectedFriend = state.friends.firstOrNull { it.contact.id == state.selectedFriendId }
    val isEmpty = !state.isLoading && !state.hasFriends
    val contentMode = when {
        state.isLoading -> CreateChatContentMode.Loading
        isEmpty -> CreateChatContentMode.NoFriends
        state.friends.isEmpty() -> CreateChatContentMode.NoResults
        else -> CreateChatContentMode.Friends
    }
    val listState = rememberLazyListState()
    val keyboardController = LocalSoftwareKeyboardController.current
    val motion = MaterialTheme.motionScheme

    // The keystrokes stay in the text field (R-PERF-10): the ViewModel hears one query per pause,
    // and that query is what the server searches for.
    LaunchedEffect(searchState) {
        snapshotFlow { searchState.text.toString() }
            .map(MetoUserSearch::normalize)
            .distinctUntilChanged()
            .debounce(MetoUserSearch.DEBOUNCE_MILLIS)
            .collect { query -> onAction(CreateChatAction.SearchQueryChanged(query)) }
    }

    LaunchedEffect(searchQuery) {
        listState.scrollToItem(0)
    }

    ContactsSheetLayout(
        title = stringResource(Res.string.create_chat_title),
        subtitle = stringResource(Res.string.create_chat_subtitle),
        toastState = toastState,
        modifier = modifier,
    ) {
        Spacer(Modifier.height(MetoSpacing.lg))
        // The device knowing friends is what keeps the search box: a search without matches must not
        // take away the way to change or clear the query.
        if (state.isLoading || state.hasFriends) {
            CreateChatSearchField(
                state = searchState,
                onSearch = { keyboardController?.hide() },
            )
            Spacer(Modifier.height(MetoSpacing.lg))
            FriendsSectionHeader(
                query = searchQuery,
                count = state.friends.size,
                isLoading = state.isLoading,
            )
            Spacer(Modifier.height(MetoSpacing.sm))
        }

        CreateChatContentArea(
            state = state,
            contentMode = contentMode,
            friends = state.friends,
            listState = listState,
            searchQuery = searchQuery,
            onAction = onAction,
            onClearSearch = { searchState.clearText() },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )

        Spacer(Modifier.height(MetoSpacing.md))
        AnimatedContent(
            targetState = selectedFriend,
            modifier = Modifier.fillMaxWidth(),
            contentKey = { it?.contact?.id },
            transitionSpec = {
                (
                    expandVertically(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec())
                ).togetherWith(
                    shrinkVertically(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
                )
            },
            label = "selectedChatFriend",
        ) { friend ->
            if (friend != null) {
                SelectedFriendSummary(
                    friend = friend,
                    onClear = { onAction(CreateChatAction.FriendClicked(friend.contact.id)) },
                )
            }
        }
        Spacer(Modifier.height(MetoSpacing.sm))
        val actionText = when {
            isEmpty -> stringResource(Res.string.create_chat_action_add_friend)
            selectedFriend == null -> stringResource(Res.string.create_chat_action_select_friend)
            else -> stringResource(Res.string.create_chat_action_create)
        }
        val onPrimaryAction: () -> Unit = if (isEmpty) {
            onAddFriend
        } else {
            { onAction(CreateChatAction.CreateClicked) }
        }
        MetoPrimaryButton(
            text = actionText,
            onClick = onPrimaryAction,
            enabled = isEmpty || state.canCreate,
            loading = state.isCreating,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun CreateChatContentArea(
    state: CreateChatUiState,
    contentMode: CreateChatContentMode,
    friends: List<FriendOptionUi>,
    listState: LazyListState,
    searchQuery: String,
    onAction: (CreateChatAction) -> Unit,
    onClearSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = MaterialTheme.motionScheme
    Box(modifier = modifier) {
        AnimatedVisibility(
            visible = contentMode == CreateChatContentMode.Loading || contentMode == CreateChatContentMode.Friends,
            modifier = Modifier.fillMaxSize(),
            enter = fadeIn(motion.fastEffectsSpec()),
            exit = fadeOut(motion.fastEffectsSpec()),
        ) {
            FriendList(
                state = state,
                friends = friends,
                listState = listState,
                onAction = onAction,
            )
        }
        AnimatedVisibility(
            visible = contentMode == CreateChatContentMode.NoFriends ||
                contentMode == CreateChatContentMode.NoResults,
            modifier = Modifier.fillMaxSize(),
            enter = fadeIn(motion.fastEffectsSpec()),
            exit = fadeOut(motion.fastEffectsSpec()),
        ) {
            AnimatedContent(
                targetState = contentMode,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    fadeIn(motion.fastEffectsSpec()).togetherWith(fadeOut(motion.fastEffectsSpec()))
                },
                label = "createChatEmptyContent",
            ) { mode ->
                when (mode) {
                    CreateChatContentMode.NoFriends -> NoFriendsState()
                    CreateChatContentMode.NoResults -> NoMatchingFriends(
                        query = searchQuery,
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
private fun CreateChatSearchField(
    state: TextFieldState,
    onSearch: () -> Unit,
) {
    val hasText by remember(state) { derivedStateOf { state.text.isNotEmpty() } }
    val motion = MaterialTheme.motionScheme
    MetoTextField(
        state = state,
        label = stringResource(Res.string.create_chat_search),
        leadingIcon = MetoIcons.Search,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        onKeyboardAction = { onSearch() },
        trailingIcon = {
            AnimatedVisibility(
                visible = hasText,
                enter = fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec()),
                exit = fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec()),
            ) {
                IconButton(onClick = { state.clearText() }) {
                    Icon(
                        painter = painterResource(MetoIcons.Cancel),
                        contentDescription = stringResource(Res.string.create_chat_search_clear),
                    )
                }
            }
        },
    )
}

@Composable
private fun FriendsSectionHeader(query: String, count: Int, isLoading: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(
                if (query.isBlank()) Res.string.create_chat_section_friends
                else Res.string.create_chat_section_results,
            ),
            style = MaterialTheme.typography.titleSmall,
        )
        if (!isLoading) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xxs),
                )
            }
        }
    }
}

@Composable
private fun FriendList(
    state: CreateChatUiState,
    friends: List<FriendOptionUi>,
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
                UserListItemPlaceholder(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .background(MaterialTheme.colorScheme.surfaceBright),
                )
            }
        } else {
            items(items = friends, key = { it.contact.id }, contentType = { CONTENT_TYPE_FRIEND }) { friend ->
                FriendOptionItem(
                    friend = friend,
                    selected = friend.contact.id == state.selectedFriendId,
                    onClick = { onAction(CreateChatAction.FriendClicked(friend.contact.id)) },
                    modifier = Modifier.fillMaxWidth().animateItem(),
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
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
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

@Composable
private fun SelectedFriendSummary(friend: FriendOptionUi, onClear: () -> Unit) {
    val haptics = rememberMetoHaptics()
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm),
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MetoAvatar(
                imageUrl = friend.contact.avatarUrl,
                contentDescription = null,
                size = MetoSpacing.xxl,
                isOnline = friend.isOnline,
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs)) {
                Text(
                    text = friend.contact.fullName ?: friend.contact.nickname,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (friend.contact.fullName != null) {
                        friend.contact.nickname
                    } else {
                        stringResource(Res.string.create_chat_selected)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(
                onClick = {
                    haptics.toggled(false)
                    onClear()
                },
            ) {
                Icon(
                    painter = painterResource(MetoIcons.Close),
                    contentDescription = stringResource(Res.string.create_chat_clear_selection),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }
    }
}

private enum class CreateChatContentMode {
    Loading,
    NoFriends,
    NoResults,
    Friends,
}
