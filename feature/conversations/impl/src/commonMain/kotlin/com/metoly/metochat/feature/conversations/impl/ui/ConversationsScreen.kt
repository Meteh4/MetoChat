package com.metoly.metochat.feature.conversations.impl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.MetoGlassFab
import com.metoly.metochat.core.designsystem.component.LocalMetoToastState
import com.metoly.metochat.core.designsystem.component.MetoToastHost
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.layout.LocalMetoBottomBarInset
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.ui.connectivity.OfflineBanner
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.core.ui.paging.LoadMoreFooter
import com.metoly.metochat.core.ui.paging.LoadMoreNearEnd
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.tab.OnTabReselected
import com.metoly.metochat.core.ui.user.UserListItemPlaceholder
import com.metoly.metochat.feature.conversations.impl.resources.Res
import com.metoly.metochat.feature.conversations.impl.resources.conversations_action_add_friend
import com.metoly.metochat.feature.conversations.impl.resources.conversations_action_create_chat
import com.metoly.metochat.feature.conversations.impl.resources.conversations_delete_body
import com.metoly.metochat.feature.conversations.impl.resources.conversations_delete_cancel
import com.metoly.metochat.feature.conversations.impl.resources.conversations_delete_confirm
import com.metoly.metochat.feature.conversations.impl.resources.conversations_delete_title
import com.metoly.metochat.feature.conversations.impl.resources.conversations_empty
import com.metoly.metochat.feature.conversations.impl.resources.conversations_empty_body
import com.metoly.metochat.feature.conversations.impl.resources.conversations_error_network
import com.metoly.metochat.feature.conversations.impl.resources.conversations_error_session_expired
import com.metoly.metochat.feature.conversations.impl.resources.conversations_error_unknown
import com.metoly.metochat.feature.conversations.impl.resources.conversations_title
import com.metoly.metochat.feature.conversations.impl.ui.component.ConversationListItem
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
    viewModel: ConversationsViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val toastState = rememberMetoToastState()
    val scope = rememberCoroutineScope()

    ObserveAsEvents(viewModel.effects) { effect ->
        when (effect) {
            is ConversationsEffect.ShowLoadError -> scope.launch { toastState.show(getString(effect.error.message()), MetoToastKind.Error) }
            is ConversationsEffect.ShowDeleteError -> scope.launch { toastState.show(getString(effect.error.message()), MetoToastKind.Error) }
        }
    }

    // The screen's toasts, for a modal sheet opened over it to keep in sight (R-COMP-43).
    CompositionLocalProvider(LocalMetoToastState provides toastState) {
        ConversationsScreen(
            state = state,
            toastState = toastState,
            onConversationClick = onConversationClick,
            onAddFriendClick = onAddFriendClick,
            onCreateChatClick = onCreateChatClick,
            onAction = viewModel::onAction,
        )
    }
}

/** The "Chats" tab: the signed-in user's direct conversations with live online status. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConversationsScreen(
    state: ConversationsUiState,
    toastState: MetoToastState,
    onConversationClick: (conversationId: String) -> Unit,
    onAddFriendClick: () -> Unit,
    onCreateChatClick: () -> Unit,
    onAction: (ConversationsAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val bottomBarInset = LocalMetoBottomBarInset.current
    val conversationsBackdrop = rememberMetoBackdropState()
    Scaffold(
        modifier = modifier,
        topBar = {
            Column {
                ConversationsTopBar(onAddFriendClick = onAddFriendClick)
                OfflineBanner(isOffline = state.isOffline)
            }
        },
        // The bottom inset is covered by Home's navigation bar (LocalMetoBottomBarInset).
        contentWindowInsets = ScaffoldDefaults.contentWindowInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
    ) { innerPadding ->
        val layoutDirection = LocalLayoutDirection.current
        val contentPadding = PaddingValues(
            start = innerPadding.calculateStartPadding(layoutDirection) + MetoSpacing.lg,
            top = innerPadding.calculateTopPadding() + MetoSpacing.sm,
            end = innerPadding.calculateEndPadding(layoutDirection) + MetoSpacing.lg,
            bottom = bottomBarInset + MetoSpacing.lg,
        )
        Box(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.fillMaxSize().metoBackdropSource(conversationsBackdrop)) {
                if (!state.isLoading && state.conversations.isEmpty()) {
                    EmptyConversations(
                        onCreateChatClick = onCreateChatClick,
                        onAddFriendClick = onAddFriendClick,
                        modifier = Modifier.align(Alignment.Center).padding(contentPadding),
                    )
                } else {
                    ConversationList(
                        isLoading = state.isLoading,
                        conversations = state.conversations,
                        canLoadMore = state.canLoadMore,
                        loadMoreStatus = state.loadMoreStatus,
                        contentPadding = contentPadding,
                        onConversationClick = onConversationClick,
                        onAction = onAction,
                    )
                }
            }
            // Glass blurs what is drawn behind it, so the button and the toast sit here beside the
            // list, as ChatScreen draws its glass, instead of in the Scaffold's FAB slot: that slot
            // is a separate subcomposition outside the backdrop source's subtree. The list is the
            // toast's backdrop too (R-COMP-43): the graph's own capture is not one a toast drawn
            // inside the graph can blur.
            CompositionLocalProvider(LocalMetoBackdropState provides conversationsBackdrop) {
                MetoGlassFab(
                    onClick = onCreateChatClick,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = MetoSpacing.lg, bottom = bottomBarInset + MetoSpacing.lg),
                    shape = CircleShape,
                    size = MetoSpacing.floatingActionButtonSize,
                    // MetoGlassFab's glass is the message field's by default; only the icon
                    // colour is the brand accent here.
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

    state.pendingDeletion?.let { pending ->
        DeleteConversationDialog(
            title = pending.title,
            isDeleting = state.isDeleting,
            onConfirm = { onAction(ConversationsAction.ConfirmDeletion) },
            onDismiss = { onAction(ConversationsAction.DismissDeletion) },
        )
    }
}

/** No chats yet: says what to do next instead of only that the list is empty. */
@Composable
private fun EmptyConversations(onCreateChatClick: () -> Unit, onAddFriendClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.widthIn(max = MetoSpacing.formMaxWidth),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painter = painterResource(MetoIcons.ChatBubble),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(EmptyIconSize),
        )
        Spacer(Modifier.height(MetoSpacing.lg))
        Text(
            text = stringResource(Res.string.conversations_empty),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(MetoSpacing.xs))
        Text(
            text = stringResource(Res.string.conversations_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(MetoSpacing.xl))
        FilledTonalButton(onClick = onCreateChatClick) {
            Text(stringResource(Res.string.conversations_action_create_chat))
        }
        TextButton(onClick = onAddFriendClick) {
            Text(stringResource(Res.string.conversations_action_add_friend))
        }
    }
}

private val EmptyIconSize = 48.dp

/** Confirms deleting the chat with [title]; disabled while it runs. */
@Composable
private fun DeleteConversationDialog(title: String, isDeleting: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(painter = painterResource(MetoIcons.Delete), contentDescription = null) },
        title = { Text(stringResource(Res.string.conversations_delete_title, title)) },
        text = { Text(stringResource(Res.string.conversations_delete_body)) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                enabled = !isDeleting,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text(stringResource(Res.string.conversations_delete_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isDeleting) {
                Text(stringResource(Res.string.conversations_delete_cancel))
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConversationsTopBar(onAddFriendClick: () -> Unit) {
    TopAppBar(
        title = { Text(stringResource(Res.string.conversations_title)) },
        actions = {
            IconButton(onClick = onAddFriendClick) {
                Icon(
                    painter = painterResource(MetoIcons.PersonAdd),
                    contentDescription = stringResource(Res.string.conversations_action_add_friend),
                )
            }
        },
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
                    onLongClick = { onAction(ConversationsAction.RequestDeletion(conversation.id, conversation.fullName ?: conversation.nickname)) },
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

private fun ConversationError.message(): StringResource = when (this) {
    ConversationError.Network -> Res.string.conversations_error_network
    ConversationError.SessionExpired -> Res.string.conversations_error_session_expired
    ConversationError.NotFriends, ConversationError.Blocked, ConversationError.Unknown -> Res.string.conversations_error_unknown
}
