package com.metoly.metochat.feature.chat.impl.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.MetoToastHost
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_action_scroll_to_bottom
import com.metoly.metochat.feature.chat.impl.resources.chat_empty
import com.metoly.metochat.feature.chat.impl.resources.chat_error_blank
import com.metoly.metochat.feature.chat.impl.resources.chat_error_conversation_not_found
import com.metoly.metochat.feature.chat.impl.resources.chat_error_network
import com.metoly.metochat.feature.chat.impl.resources.chat_error_session_expired
import com.metoly.metochat.feature.chat.impl.resources.chat_error_too_long
import com.metoly.metochat.feature.chat.impl.resources.chat_error_unknown
import com.metoly.metochat.feature.chat.impl.resources.chat_unavailable
import com.metoly.metochat.feature.chat.impl.ui.component.ChatComposer
import com.metoly.metochat.feature.chat.impl.ui.component.ChatTopBar
import com.metoly.metochat.feature.chat.impl.ui.component.MessageList
import com.metoly.metochat.feature.chat.impl.ui.component.MessageListPlaceholder
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** Shows the scroll-to-bottom button once the newest rows are this far out of view. */
private const val SCROLL_TO_BOTTOM_THRESHOLD = 3

@Composable
internal fun ChatDestination(
    conversationId: String,
    onNavigateBack: () -> Unit,
    viewModel: ChatViewModel = koinViewModel { parametersOf(conversationId) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val toastState = rememberMetoToastState()
    val scope = rememberCoroutineScope()

    ObserveAsEvents(viewModel.effects) { effect ->
        scope.launch { toastState.show(effect.message()) }
    }
    LifecycleResumeEffect(viewModel) {
        viewModel.onAction(ChatAction.VisibilityChanged(isVisible = true))
        onPauseOrDispose { viewModel.onAction(ChatAction.VisibilityChanged(isVisible = false)) }
    }

    ChatScreen(
        state = state,
        toastState = toastState,
        onAction = viewModel::onAction,
        onNavigateBack = onNavigateBack,
    )
}

/** One conversation: live messages, typing indicator, read receipts and the composer. */
@Composable
internal fun ChatScreen(
    state: ChatUiState,
    toastState: MetoToastState,
    onAction: (ChatAction) -> Unit,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    composerState: TextFieldState = rememberTextFieldState(),
) {
    // Stable callbacks: created once per onAction (R-PERF-9), so list rows can skip.
    val onRetry = remember(onAction) { { clientId: String -> onAction(ChatAction.RetryMessage(clientId)) } }
    val onDelete = remember(onAction) { { clientId: String -> onAction(ChatAction.DeleteMessage(clientId)) } }
    val onLoadOlder = remember(onAction) { { onAction(ChatAction.LoadOlderMessages) } }
    val onSend = remember(onAction) { { text: String -> onAction(ChatAction.SendMessage(text)) } }
    val onHasTextChanged = remember(onAction) { { hasText: Boolean -> onAction(ChatAction.InputChanged(hasText)) } }

    Scaffold(
        modifier = modifier,
        topBar = {
            ChatTopBar(
                peer = state.peer,
                isPeerOnline = state.isPeerOnline,
                isPeerTyping = state.isPeerTyping,
                onBack = onNavigateBack,
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding(),
        ) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when {
                    state.isUnavailable -> CenteredMessage(stringResource(Res.string.chat_unavailable))
                    state.isLoading -> MessageListPlaceholder()
                    else -> {
                        MessageList(
                            items = state.items,
                            isPeerTyping = state.isPeerTyping,
                            canLoadOlder = state.canLoadOlder,
                            isLoadingOlder = state.isLoadingOlder,
                            listState = listState,
                            onLoadOlder = onLoadOlder,
                            onRetry = onRetry,
                            onDelete = onDelete,
                        )
                        if (state.items.isEmpty() && !state.isPeerTyping) {
                            CenteredMessage(stringResource(Res.string.chat_empty))
                        }
                        ScrollToBottomButton(listState = listState, modifier = Modifier.align(Alignment.BottomEnd))
                    }
                }
                MetoToastHost(
                    state = toastState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(MetoSpacing.md),
                )
            }
            if (!state.isUnavailable) {
                ChatComposer(
                    state = composerState,
                    onSend = onSend,
                    onHasTextChanged = onHasTextChanged,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun ScrollToBottomButton(listState: LazyListState, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    // Derived: recomposes only when visibility flips, not on every scroll pixel (R-PERF-6).
    val isVisible by remember(listState) {
        derivedStateOf { listState.firstVisibleItemIndex > SCROLL_TO_BOTTOM_THRESHOLD }
    }
    AnimatedVisibility(
        visible = isVisible,
        enter = fadeIn() + scaleIn(),
        exit = fadeOut() + scaleOut(),
        modifier = modifier.padding(MetoSpacing.lg),
    ) {
        SmallFloatingActionButton(onClick = { scope.launch { listState.animateScrollToItem(0) } }) {
            Icon(
                painter = painterResource(MetoIcons.KeyboardArrowDown),
                contentDescription = stringResource(Res.string.chat_action_scroll_to_bottom),
            )
        }
    }
}

@Composable
private fun CenteredMessage(text: String) {
    Box(modifier = Modifier.fillMaxSize().padding(MetoSpacing.xl), contentAlignment = Alignment.Center) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

private suspend fun ChatEffect.message(): String = when (this) {
    is ChatEffect.ShowMessageError -> when (val messageError = error) {
        MessageError.Blank -> getString(Res.string.chat_error_blank)
        is MessageError.TooLong -> getString(Res.string.chat_error_too_long, messageError.maxLength)
        MessageError.ConversationNotFound -> getString(Res.string.chat_error_conversation_not_found)
        MessageError.SessionExpired -> getString(Res.string.chat_error_session_expired)
        MessageError.Network -> getString(Res.string.chat_error_network)
        MessageError.Unknown -> getString(Res.string.chat_error_unknown)
    }
    is ChatEffect.ShowConversationError -> when (error) {
        ConversationError.SessionExpired -> getString(Res.string.chat_error_session_expired)
        ConversationError.Network -> getString(Res.string.chat_error_network)
        ConversationError.NotFriends, ConversationError.Unknown -> getString(Res.string.chat_error_unknown)
    }
}
