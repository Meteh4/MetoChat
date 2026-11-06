@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.conversations.impl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.LocalMetoToastState
import com.metoly.metochat.core.designsystem.component.MetoAlertDialog
import com.metoly.metochat.core.designsystem.component.MetoDialogAction
import com.metoly.metochat.core.designsystem.component.MetoEmptyState
import com.metoly.metochat.core.designsystem.component.MetoEmptyStateVariant
import com.metoly.metochat.core.designsystem.component.MetoGlassFab
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoSecondaryButton
import com.metoly.metochat.core.designsystem.component.MetoToastAction
import com.metoly.metochat.core.designsystem.component.MetoToastHost
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.keyboard.rememberMetoKeyboardDismissOnScroll
import com.metoly.metochat.core.designsystem.layout.LocalMetoBottomBarInset
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.ui.connectivity.OfflineBanner
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.core.ui.keyboard.hasSystemKeyboardDismissal
import com.metoly.metochat.core.ui.paging.LoadMoreFooter
import com.metoly.metochat.core.ui.paging.LoadMoreNearEnd
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.tab.OnTabReselected
import com.metoly.metochat.core.ui.user.UserListItemPlaceholder
import com.metoly.metochat.feature.conversations.impl.resources.Res
import com.metoly.metochat.feature.conversations.impl.resources.conversations_action_add_friend
import com.metoly.metochat.feature.conversations.impl.resources.conversations_action_create_chat
import com.metoly.metochat.feature.conversations.impl.resources.conversations_archive_failed
import com.metoly.metochat.feature.conversations.impl.resources.conversations_archive_undo
import com.metoly.metochat.feature.conversations.impl.resources.conversations_archived_confirmation
import com.metoly.metochat.feature.conversations.impl.resources.conversations_delete_body
import com.metoly.metochat.feature.conversations.impl.resources.conversations_delete_cancel
import com.metoly.metochat.feature.conversations.impl.resources.conversations_delete_confirm
import com.metoly.metochat.feature.conversations.impl.resources.conversations_delete_title
import com.metoly.metochat.feature.conversations.impl.resources.conversations_empty_archive
import com.metoly.metochat.feature.conversations.impl.resources.conversations_empty_archive_back
import com.metoly.metochat.feature.conversations.impl.resources.conversations_empty_archive_body
import com.metoly.metochat.feature.conversations.impl.resources.conversations_empty_archive_offline_body
import com.metoly.metochat.feature.conversations.impl.resources.conversations_empty_body
import com.metoly.metochat.feature.conversations.impl.resources.conversations_empty_headline
import com.metoly.metochat.feature.conversations.impl.resources.conversations_empty_offline_body
import com.metoly.metochat.feature.conversations.impl.resources.conversations_empty_offline_title
import com.metoly.metochat.feature.conversations.impl.resources.conversations_empty_search
import com.metoly.metochat.feature.conversations.impl.resources.conversations_empty_search_body
import com.metoly.metochat.feature.conversations.impl.resources.conversations_empty_search_clear
import com.metoly.metochat.feature.conversations.impl.resources.conversations_empty_search_offline_body
import com.metoly.metochat.feature.conversations.impl.resources.conversations_error_network
import com.metoly.metochat.feature.conversations.impl.resources.conversations_error_session_expired
import com.metoly.metochat.feature.conversations.impl.resources.conversations_error_unknown
import com.metoly.metochat.feature.conversations.impl.resources.conversations_pin_failed
import com.metoly.metochat.feature.conversations.impl.resources.conversations_search_failed
import com.metoly.metochat.feature.conversations.impl.resources.conversations_search_failed_body
import com.metoly.metochat.feature.conversations.impl.resources.conversations_search_failed_retry
import com.metoly.metochat.feature.conversations.impl.resources.conversations_unarchived_confirmation
import com.metoly.metochat.feature.conversations.impl.ui.component.ConversationListItem
import com.metoly.metochat.feature.conversations.impl.ui.component.ConversationsTopChrome
import com.metoly.metochat.feature.conversations.impl.ui.model.ConversationListFilter
import com.metoly.metochat.feature.conversations.impl.ui.model.ConversationItemUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

private const val PLACEHOLDER_COUNT = 5
private const val CONTENT_TYPE_PLACEHOLDER = "placeholder"
private const val CONTENT_TYPE_CONVERSATION = "conversation"
private const val CONTENT_TYPE_LOAD_MORE = "load_more"
private const val KEY_LOAD_MORE = "load_more"

/** Farther down than this, a jump to the top skips most of the way instead of scrolling it all. */
private const val SCROLL_TO_TOP_JUMP_INDEX = 10

@Composable
internal fun ConversationsDestination(
    onConversationClick: (conversationId: String) -> Unit,
    onAddFriendClick: () -> Unit,
    onCreateChatClick: () -> Unit,
    onContactClick: (String) -> Unit,
    viewModel: ConversationsViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // The count is its own flow: a new message in the Archive must not rebuild every row (R-PERF-8).
    val archivedUnreadCount by viewModel.archivedUnreadCount.collectAsStateWithLifecycle()
    val toastState = rememberMetoToastState()
    val scope = rememberCoroutineScope()

    LifecycleResumeEffect(viewModel) {
        viewModel.onAction(ConversationsAction.Resumed)
        onPauseOrDispose { }
    }

    ObserveAsEvents(viewModel.effects) { effect ->
        when (effect) {
            is ConversationsEffect.ShowLoadError -> scope.launch { toastState.show(getString(effect.error.message()), MetoToastKind.Error) }
            is ConversationsEffect.ShowDeleteError -> scope.launch { toastState.show(getString(effect.error.message()), MetoToastKind.Error) }
            is ConversationsEffect.ShowPinError -> scope.launch { toastState.show(getString(effect.error.pinMessage()), MetoToastKind.Error) }
            is ConversationsEffect.ShowArchiveError ->
                scope.launch { toastState.show(getString(effect.error.archiveMessage()), MetoToastKind.Error) }
            is ConversationsEffect.ConversationArchived -> scope.launch {
                // The row is gone from this list, which on a quiet list says nothing on its own: the
                // toast says it happened, and gives the way back (ADR 0033).
                toastState.show(
                    message = getString(
                        if (effect.archived) {
                            Res.string.conversations_archived_confirmation
                        } else {
                            Res.string.conversations_unarchived_confirmation
                        },
                    ),
                    kind = MetoToastKind.Success,
                    action = MetoToastAction(
                        label = getString(Res.string.conversations_archive_undo),
                        onAction = { viewModel.onAction(ConversationsAction.SetArchived(effect.conversationId, !effect.archived)) },
                    ),
                )
            }
        }
    }

    // The screen's toasts, for a modal sheet opened over it to keep in sight (R-COMP-43).
    CompositionLocalProvider(LocalMetoToastState provides toastState) {
        ConversationsScreen(
            state = state,
            toastState = toastState,
            onConversationClick = onConversationClick,
            onContactClick = onContactClick,
            onAddFriendClick = onAddFriendClick,
            onCreateChatClick = onCreateChatClick,
            onAction = viewModel::onAction,
            archivedUnreadCount = archivedUnreadCount,
        )
    }
}

/** The "Chats" tab: the signed-in user's direct conversations with live online status. */
@Composable
internal fun ConversationsScreen(
    state: ConversationsUiState,
    toastState: MetoToastState,
    onConversationClick: (conversationId: String) -> Unit,
    onAddFriendClick: () -> Unit,
    onCreateChatClick: () -> Unit,
    onAction: (ConversationsAction) -> Unit,
    modifier: Modifier = Modifier,
    /** Unread messages waiting in the Archive, worn by its pill (ADR 0033). */
    archivedUnreadCount: Int = 0,
    onContactClick: (String) -> Unit = {},
) {
    val bottomBarInset = LocalMetoBottomBarInset.current
    val conversationsBackdrop = rememberMetoBackdropState()
    // The search box's text lives here, not in the ViewModel (R-PERF-10).
    val searchFieldState = rememberTextFieldState()
    val searchFocus = remember { FocusRequester() }
    // The keyboard comes up with the search bar.
    LaunchedEffect(state.isSearchOpen) {
        if (state.isSearchOpen) searchFocus.requestFocus()
    }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // Whether the search field holds focus, so a scroll of the results can put the keyboard away
    // (ADR 0061) — reading the list is what the keyboard was covering.
    var isSearchFocused by remember { mutableStateOf(false) }
    val dismissKeyboardOnScroll = rememberMetoKeyboardDismissOnScroll(
        isKeyboardUp = isSearchFocused && !hasSystemKeyboardDismissal,
    ) {
        focusManager.clearFocus()
        keyboard?.hide()
    }
    // The welcome and the FAB agree on the same known-empty All-list condition.
    val showWelcomeEmpty = state.isWelcomeEmpty
    Scaffold(
        modifier = modifier,
        // The glass chrome floats over the list instead of filling the top bar slot: glass blurs
        // only what is drawn behind it (R-COMP-42).
        // The bottom inset is covered by Home's navigation bar (LocalMetoBottomBarInset).
        contentWindowInsets = ScaffoldDefaults.contentWindowInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding).consumeWindowInsets(innerPadding)) {
            OfflineBanner(isOffline = state.isOffline)
            // The list runs underneath the floating glass chrome, which blurs it; its padding
            // follows the chrome's height in the layout phase only.
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                var topBarHeight by remember { mutableIntStateOf(0) }
                val density = LocalDensity.current
                val topBarInset = remember(density) { { with(density) { topBarHeight.toDp() } } }
                val layoutDirection = LocalLayoutDirection.current
                val contentPadding = PaddingValues(
                    start = innerPadding.calculateStartPadding(layoutDirection) + MetoSpacing.lg,
                    top = topBarInset() + MetoSpacing.sm,
                    end = innerPadding.calculateEndPadding(layoutDirection) + MetoSpacing.lg,
                    bottom = bottomBarInset + MetoSpacing.lg,
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(dismissKeyboardOnScroll)
                        .metoBackdropSource(conversationsBackdrop),
                ) {
                    when {
                        // The server could not answer the term: say that, and offer the retry, so a
                        // failure never wears the face of "no chats match" (R-PAGE-8).
                        !state.isLoading && state.isSearchFailed -> SearchFailedConversations(
                            onRetry = { onAction(ConversationsAction.RetryLoadMore) },
                            modifier = Modifier.align(Alignment.Center).padding(contentPadding),
                        )
                        // An empty Archive says what the Archive is, and never wears the "no chats
                        // yet" of a fresh account or the "no chats match" of a narrowed list.
                        !state.isLoading && state.conversations.isEmpty() && state.isArchiveSelected && state.query.isBlank() ->
                            EmptyArchive(
                                // Offline with nothing stored the Archive is not empty, it is not
                                // here yet: saying "no archived chats" would be a claim about the
                                // account made from a device that has not seen it (§8.8).
                                isKnown = state.isListLoaded,
                                onBackToChats = { onAction(ConversationsAction.SelectFilter(ConversationListFilter.All)) },
                                modifier = Modifier.align(Alignment.Center).padding(contentPadding),
                            )
                        // The search and filters came up empty: not "no chats yet".
                        !state.isLoading && state.conversations.isEmpty() && state.isFiltering -> NoMatchingConversations(
                            // Offline only the pages on the device could be searched, and saying
                            // "no chats found" for that would be a lie the user cannot see.
                            searchedOnDeviceOnly = state.isOffline && state.query.isNotBlank(),
                            onClear = {
                                searchFieldState.clearText()
                                onAction(ConversationsAction.ClearSearchAndFilters)
                            },
                            modifier = Modifier.align(Alignment.Center).padding(contentPadding),
                        )
                        showWelcomeEmpty -> EmptyConversations(
                            onCreateChatClick = onCreateChatClick,
                            modifier = Modifier.fillMaxSize().padding(contentPadding),
                        )
                        !state.isLoading && state.conversations.isEmpty() -> OfflineConversations(
                            modifier = Modifier.align(Alignment.Center).padding(contentPadding),
                        )
                        else -> ConversationList(
                            isLoading = state.isLoading,
                            conversations = state.conversations,
                            canLoadMore = state.canLoadMore,
                            loadMoreStatus = state.loadMoreStatus,
                            contentPadding = contentPadding,
                            onConversationClick = onConversationClick,
                            onContactClick = onContactClick,
                            onAction = onAction,
                        )
                    }
                }
                // Glass blurs what is drawn behind it, so the chrome, the button and the toast sit
                // here beside the list, as ChatScreen draws its glass, instead of in the Scaffold's
                // slots. Those are separate subcompositions outside the backdrop source's subtree.
                // The list is the toast's backdrop too (R-COMP-43): the graph's own capture is not
                // one a toast drawn inside the graph can blur.
                CompositionLocalProvider(LocalMetoBackdropState provides conversationsBackdrop) {
                    ConversationsTopChrome(
                        isSearching = state.isSearchOpen,
                        filter = state.filter,
                        archivedUnreadCount = archivedUnreadCount,
                        searchFieldState = searchFieldState,
                        searchFocus = searchFocus,
                        onSearchQueryChange = { query -> onAction(ConversationsAction.SearchQueryChanged(query)) },
                        onOpenSearch = { onAction(ConversationsAction.OpenSearch) },
                        onCloseSearch = {
                            searchFieldState.clearText()
                            onAction(ConversationsAction.CloseSearch)
                        },
                        onFilterSelect = { filter -> onAction(ConversationsAction.SelectFilter(filter)) },
                        onAddFriendClick = onAddFriendClick,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .onSizeChanged { size -> topBarHeight = size.height }
                            .onFocusChanged { isSearchFocused = it.isFocused },
                    )
                    if (!showWelcomeEmpty) MetoGlassFab(
                        onClick = onCreateChatClick,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = MetoSpacing.lg, bottom = bottomBarInset + MetoSpacing.lg),
                        shape = CircleShape,
                        size = MetoSpacing.floatingActionButtonSize,
                        // MetoGlassFab's glass is the message field's by default; only the icon
                        // color is the brand accent here.
                        contentColor = MaterialTheme.colorScheme.primary,
                    ) {
                        Icon(
                            painter = painterResource(MetoIcons.AddComment),
                            contentDescription = stringResource(Res.string.conversations_action_create_chat),
                        )
                    }

                    // Feedback on the whole screen, so it is drawn last: nothing covers a toast.
                    MetoToastHost(
                        state = toastState,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = bottomBarInset + MetoSpacing.md)
                            .padding(horizontal = MetoSpacing.lg),
                    )
                }
            }
        }
    }

    state.pendingDeletion?.let { pending ->
        DeleteConversationDialog(
            title = pending.title,
            isDeleting = state.isDeleting,
            onConfirm = { onAction(ConversationsAction.ConfirmDeletion) },
            onDismiss = { onAction(ConversationsAction.DismissDeletion) },
        )
    }
}

/** First-use All list: one clear action; Add friend remains in the top chrome. */
@Composable
private fun EmptyConversations(onCreateChatClick: () -> Unit, modifier: Modifier = Modifier) {
    MetoEmptyState(
        icon = null,
        title = stringResource(Res.string.conversations_empty_headline),
        body = stringResource(Res.string.conversations_empty_body),
        modifier = modifier,
        variant = MetoEmptyStateVariant.Welcome,
        action = {
            MetoPrimaryButton(text = stringResource(Res.string.conversations_action_create_chat), onClick = onCreateChatClick)
        },
    )
}

/** No local chats while offline is not evidence that the account has no chats. */
@Composable
private fun OfflineConversations(modifier: Modifier = Modifier) {
    MetoEmptyState(
        icon = MetoIcons.ChatBubble,
        title = stringResource(Res.string.conversations_empty_offline_title),
        body = stringResource(Res.string.conversations_empty_offline_body),
        modifier = modifier,
    )
}

/**
 * Nothing has been archived: says what the Archive is for, instead of the empty list's news — and
 * when the device has not seen the Archive yet (offline, nothing stored) it says that instead of
 * claiming the account has none (ADR 0033, §8.8).
 */
@Composable
private fun EmptyArchive(isKnown: Boolean, onBackToChats: () -> Unit, modifier: Modifier = Modifier) {
    MetoEmptyState(
        icon = MetoIcons.Archive,
        title = stringResource(Res.string.conversations_empty_archive),
        body = stringResource(
            if (isKnown) Res.string.conversations_empty_archive_body else Res.string.conversations_empty_archive_offline_body,
        ),
        modifier = modifier,
        action = {
            MetoSecondaryButton(text = stringResource(Res.string.conversations_empty_archive_back), onClick = onBackToChats)
        },
    )
}

/**
 * The server could not answer the term. Deliberately not the same face as [NoMatchingConversations]:
 * "we could not look" and "there is nothing there" are different news, and only one of them is
 * worth retyping a name for.
 */
@Composable
private fun SearchFailedConversations(onRetry: () -> Unit, modifier: Modifier = Modifier) {
    MetoEmptyState(
        icon = MetoIcons.Error,
        title = stringResource(Res.string.conversations_search_failed),
        body = stringResource(Res.string.conversations_search_failed_body),
        modifier = modifier,
        tint = MaterialTheme.colorScheme.error,
        action = {
            MetoSecondaryButton(text = stringResource(Res.string.conversations_search_failed_retry), onClick = onRetry)
        },
    )
}

/**
 * The search and filters found nothing: answers "no chats match" — never "no chats yet", which
 * would send a user who has chats looking for the way to make one — and offers the way back. With
 * no connection it says that only the device's own chats were searched, because a term that is not
 * on this device is not a chat that does not exist (R-PAGE-8, R-COMP-53).
 */
@Composable
private fun NoMatchingConversations(
    searchedOnDeviceOnly: Boolean,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    MetoEmptyState(
        icon = MetoIcons.Search,
        title = stringResource(Res.string.conversations_empty_search),
        body = stringResource(
            if (searchedOnDeviceOnly) {
                Res.string.conversations_empty_search_offline_body
            } else {
                Res.string.conversations_empty_search_body
            },
        ),
        modifier = modifier,
        action = {
            MetoSecondaryButton(text = stringResource(Res.string.conversations_empty_search_clear), onClick = onClear)
        },
    )
}

/** Confirms deleting the chat with [title]; disabled while it runs. */
@Composable
private fun DeleteConversationDialog(title: String, isDeleting: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    MetoAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.conversations_delete_title, title),
        body = stringResource(Res.string.conversations_delete_body),
        icon = MetoIcons.Delete,
        tint = MaterialTheme.colorScheme.error,
        confirm = MetoDialogAction(
            text = stringResource(Res.string.conversations_delete_confirm),
            onClick = onConfirm,
            loading = isDeleting,
            isDestructive = true,
        ),
        dismiss = MetoDialogAction(text = stringResource(Res.string.conversations_delete_cancel), onClick = onDismiss),
    )
}

@Composable
private fun ConversationList(
    isLoading: Boolean,
    conversations: ImmutableList<ConversationItemUi>,
    canLoadMore: Boolean,
    loadMoreStatus: LoadMoreStatus,
    contentPadding: PaddingValues,
    onConversationClick: (conversationId: String) -> Unit,
    onContactClick: (String) -> Unit,
    onAction: (ConversationsAction) -> Unit,
) {
    val listState = rememberLazyListState()
    // Tapping the Chats tab again goes back to the newest chats.
    OnTabReselected {
        if (listState.firstVisibleItemIndex > SCROLL_TO_TOP_JUMP_INDEX) listState.scrollToItem(SCROLL_TO_TOP_JUMP_INDEX)
        listState.animateScrollToItem(0)
    }
    LoadMoreNearEnd(
        listState = listState,
        canLoadMore = canLoadMore && !isLoading,
        status = loadMoreStatus,
        onLoadMore = { onAction(ConversationsAction.LoadMore) },
    )
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        if (isLoading) {
            items(count = PLACEHOLDER_COUNT, contentType = { CONTENT_TYPE_PLACEHOLDER }) {
                UserListItemPlaceholder(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .background(MaterialTheme.colorScheme.surfaceBright),
                )
            }
        } else {
            items(items = conversations, key = { it.id }, contentType = { CONTENT_TYPE_CONVERSATION }) { conversation ->
                ConversationListItem(
                    conversation = conversation,
                    onClick = { onConversationClick(conversation.id) },
                    onAvatarClick = conversation.peerId?.let { peerId -> { onContactClick(peerId) } },
                    onSetPinned = { pinned -> onAction(ConversationsAction.SetPinned(conversation.id, pinned)) },
                    onSetArchived = { archived -> onAction(ConversationsAction.SetArchived(conversation.id, archived)) },
                    onDelete = {
                        onAction(ConversationsAction.RequestDeletion(conversation.id, conversation.fullName ?: conversation.nickname))
                    },
                    modifier = Modifier.fillMaxWidth().animateItem(),
                )
            }
            if (loadMoreStatus != LoadMoreStatus.Idle) {
                item(key = KEY_LOAD_MORE, contentType = CONTENT_TYPE_LOAD_MORE) {
                    LoadMoreFooter(
                        status = loadMoreStatus,
                        onRetry = { onAction(ConversationsAction.RetryLoadMore) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }
}

internal fun ConversationError.message(): StringResource = when (this) {
    ConversationError.Network -> Res.string.conversations_error_network
    ConversationError.SessionExpired -> Res.string.conversations_error_session_expired
    ConversationError.NotFriends, ConversationError.Blocked, ConversationError.Unknown -> Res.string.conversations_error_unknown
}

/** A pin that could not be stored is its own news, not a failed list load. */
internal fun ConversationError.pinMessage(): StringResource = when (this) {
    ConversationError.SessionExpired -> Res.string.conversations_error_session_expired
    ConversationError.Network, ConversationError.NotFriends, ConversationError.Blocked, ConversationError.Unknown ->
        Res.string.conversations_pin_failed
}

/** An archive that could not be stored is its own news too (ADR 0033). */
internal fun ConversationError.archiveMessage(): StringResource = when (this) {
    ConversationError.SessionExpired -> Res.string.conversations_error_session_expired
    ConversationError.Network, ConversationError.NotFriends, ConversationError.Blocked, ConversationError.Unknown ->
        Res.string.conversations_archive_failed
}
