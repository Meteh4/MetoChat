package com.metoly.metochat.feature.contacts.impl.ui.createchat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.LocalMetoToaster
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.core.ui.paging.LoadMoreFooter
import com.metoly.metochat.core.ui.paging.LoadMoreNearEnd
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.user.UserListItemPlaceholder
import com.metoly.metochat.feature.contacts.impl.resources.Res
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_action_create
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_empty
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_message_created
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_title
import com.metoly.metochat.feature.contacts.impl.ui.component.ContactsSheetLayout
import com.metoly.metochat.feature.contacts.impl.ui.createchat.component.FriendOptionItem
import com.metoly.metochat.feature.contacts.impl.ui.message.message
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

private const val PLACEHOLDER_COUNT = 5
private const val CONTENT_TYPE_PLACEHOLDER = "placeholder"
private const val CONTENT_TYPE_FRIEND = "friend"
private const val CONTENT_TYPE_LOAD_MORE = "load_more"
private const val KEY_LOAD_MORE = "load_more"

@Composable
internal fun CreateChatDestination(
    onChatCreated: () -> Unit,
    viewModel: CreateChatViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val toastState = rememberMetoToastState()
    val appToaster = LocalMetoToaster.current
    val scope = rememberCoroutineScope()

    ObserveAsEvents(viewModel.effects) { effect ->
        when (effect) {
            // The app-wide toaster outlives this sheet, which closes right away.
            is CreateChatEffect.ChatCreated -> scope.launch {
                appToaster.show(getString(Res.string.create_chat_message_created))
                onChatCreated()
            }
            is CreateChatEffect.ShowFriendsError -> scope.launch { toastState.show(getString(effect.error.message())) }
            is CreateChatEffect.ShowCreateError -> scope.launch { toastState.show(getString(effect.error.message())) }
        }
    }

    CreateChatScreen(state = state, toastState = toastState, onAction = viewModel::onAction)
}

/** Bottom sheet: choose one friend and start (or reopen) a direct chat. */
@Composable
internal fun CreateChatScreen(
    state: CreateChatUiState,
    toastState: MetoToastState,
    onAction: (CreateChatAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    ContactsSheetLayout(
        title = stringResource(Res.string.create_chat_title),
        toastState = toastState,
        modifier = modifier,
    ) {
        Spacer(Modifier.height(MetoSpacing.lg))
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (!state.isLoading && state.friends.isEmpty()) {
                Text(
                    text = stringResource(Res.string.create_chat_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center),
                )
            } else {
                FriendList(state = state, onAction = onAction)
            }
        }
        Spacer(Modifier.height(MetoSpacing.md))
        MetoPrimaryButton(
            text = stringResource(Res.string.create_chat_action_create),
            onClick = { onAction(CreateChatAction.CreateClicked) },
            enabled = state.canCreate,
            loading = state.isCreating,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun FriendList(state: CreateChatUiState, onAction: (CreateChatAction) -> Unit) {
    val listState = rememberLazyListState()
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
            items(count = PLACEHOLDER_COUNT, contentType = { CONTENT_TYPE_PLACEHOLDER }) {
                UserListItemPlaceholder(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .background(MaterialTheme.colorScheme.surfaceBright),
                )
            }
        } else {
            items(items = state.friends, key = { it.contact.id }, contentType = { CONTENT_TYPE_FRIEND }) { friend ->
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
