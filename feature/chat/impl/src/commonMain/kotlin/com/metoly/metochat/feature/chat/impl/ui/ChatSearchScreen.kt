package com.metoly.metochat.feature.chat.impl.ui

import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.keyboard.rememberMetoKeyboardDismissOnScroll
import com.metoly.metochat.core.ui.keyboard.hasSystemKeyboardDismissal
import com.metoly.metochat.feature.chat.impl.ui.component.ChatSearchBar
import com.metoly.metochat.feature.chat.impl.ui.component.ChatSearchResults
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** Owns only search UI; the chat entry and its scroll position remain on the back stack. */
@Composable
internal fun ChatSearchDestination(
    conversationId: String,
    onBack: () -> Unit,
    onOpenResult: (String) -> Unit,
    viewModel: ChatSearchViewModel = koinViewModel(parameters = { parametersOf(conversationId) }),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ChatSearchScreen(state, viewModel::onAction, onBack, onOpenResult)
}

@Composable
internal fun ChatSearchScreen(
    state: ChatSearchUi,
    onAction: (ChatSearchAction) -> Unit,
    onBack: () -> Unit,
    onOpenResult: (String) -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val field = rememberTextFieldState()
    val focus = remember { FocusRequester() }
    val list = rememberLazyListState()
    val backdrop = rememberMetoBackdropState()
    var topBarHeight by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val inset = remember(density) { { with(density) { topBarHeight.toDp() } } }
    LaunchedEffect(Unit) { focus.requestFocus() }
    // Whether the search field holds focus, so a scroll of the results can put the keyboard away
    // (ADR 0061) — reading a result is what the keyboard was covering.
    var isSearchFocused by remember { mutableStateOf(false) }
    val dismissKeyboardOnScroll = rememberMetoKeyboardDismissOnScroll(
        isKeyboardUp = isSearchFocused && !hasSystemKeyboardDismissal,
    ) {
        focusManager.clearFocus()
        keyboard?.hide()
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .imePadding(),
    ) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().metoBackdropSource(backdrop)) {
                ChatSearchResults(
                    state = state, listState = list, onOpenResult = { keyboard?.hide(); onOpenResult(it) },
                    onLoadMore = { onAction(ChatSearchAction.LoadMore) },
                    onRetry = { onAction(ChatSearchAction.Retry) }, topInset = inset,
                    modifier = dismissKeyboardOnScroll,
                )
            }
            CompositionLocalProvider(LocalMetoBackdropState provides backdrop) {
                ChatSearchBar(
                    resultCount = state.results.size.takeIf { state.isLoaded && state.results.isNotEmpty() },
                    hasMoreResults = state.hasMore, isSearching = state.isSearching,
                    fieldState = field, focusRequester = focus,
                    onQueryChange = { onAction(ChatSearchAction.QueryChanged(it)) }, onClose = { keyboard?.hide(); onBack() },
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .onSizeChanged { topBarHeight = it.height }
                        .onFocusChanged { isSearchFocused = it.isFocused },
                )
            }
        }
    }
}
