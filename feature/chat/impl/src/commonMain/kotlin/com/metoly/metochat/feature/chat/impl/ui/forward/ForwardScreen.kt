@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.forward

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.LocalMetoToaster
import com.metoly.metochat.core.designsystem.component.MetoSettingTile
import com.metoly.metochat.core.designsystem.component.MetoTextField
import com.metoly.metochat.core.designsystem.component.MetoToastAction
import com.metoly.metochat.core.designsystem.component.MetoToastHost
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.keyboard.rememberKeyboardDismisser
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.ui.avatar.MetoAvatar
import com.metoly.metochat.core.ui.connectivity.OfflineBanner
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.core.designsystem.keyboard.dismissKeyboardOnDrag
import com.metoly.metochat.core.ui.paging.LOAD_MORE_THRESHOLD
import com.metoly.metochat.core.ui.paging.LoadMoreFooter
import com.metoly.metochat.core.ui.paging.LoadMoreNearEnd
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.user.MetoUserSearch
import com.metoly.metochat.core.ui.user.UserTilePlaceholder
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_forward_archived
import com.metoly.metochat.feature.chat.impl.resources.chat_forward_archived_supporting
import com.metoly.metochat.feature.chat.impl.resources.chat_forward_empty
import com.metoly.metochat.feature.chat.impl.resources.chat_forward_empty_hint
import com.metoly.metochat.feature.chat.impl.resources.chat_forward_no_match_hint
import com.metoly.metochat.feature.chat.impl.resources.chat_forward_no_results
import com.metoly.metochat.feature.chat.impl.resources.chat_forward_open
import com.metoly.metochat.feature.chat.impl.resources.chat_forward_search_on_device
import com.metoly.metochat.feature.chat.impl.resources.chat_forward_search_placeholder
import com.metoly.metochat.feature.chat.impl.resources.chat_forward_subtitle
import com.metoly.metochat.feature.chat.impl.resources.chat_forward_title
import com.metoly.metochat.feature.chat.impl.resources.chat_group_member_count_many
import com.metoly.metochat.feature.chat.impl.resources.chat_group_member_count_one
import com.metoly.metochat.feature.chat.impl.resources.chat_group_untitled
import com.metoly.metochat.feature.chat.impl.resources.chat_search_clear
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** How much of the screen the picker takes: nearly all, like the contacts sheets (ADR 0005 §8). */
private const val SHEET_HEIGHT_FRACTION = 0.92f

/** How many empty tiles stand in for the first page of chats while it loads. */
private const val PLACEHOLDER_COUNT = 5

private val EmptyIconSize = 48.dp
private val ForwardIconSize = 20.dp
private val ProgressSize = 20.dp
private val ProgressStroke = 2.dp

private const val CONTENT_TYPE_PLACEHOLDER = "forward_placeholder"
private const val CONTENT_TYPE_TARGET = "forward_target"
private const val CONTENT_TYPE_EMPTY = "forward_empty"
private const val CONTENT_TYPE_FOOTER = "forward_footer"
private const val KEY_EMPTY = "forward_empty"
private const val KEY_FOOTER = "forward_footer"

/**
 * The forward picker, opened as a bottom sheet over the chat (ADR 0005 §8).
 *
 * A tap forwards at once, so the confirmation is posted to the app-wide toaster before the sheet
 * closes — a toast in the sheet's own host would be gone with it, and only the app-wide one is
 * still there to offer the way to the chat the message reached (R-COMP-43). What fails keeps the
 * sheet open and is drawn inside it, because a modal sheet covers the screen's own host.
 */
@Composable
internal fun ForwardMessagesDestination(
    sourceMessageId: String,
    onClose: () -> Unit,
    onOpenConversation: (conversationId: String) -> Unit,
    viewModel: ForwardViewModel = koinViewModel { parametersOf(sourceMessageId) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val toastState = rememberMetoToastState()
    val toaster = LocalMetoToaster.current
    val scope = rememberCoroutineScope()
    val onAction: (ForwardAction) -> Unit = remember(viewModel) { viewModel::onAction }

    ObserveAsEvents(viewModel.effects) { effect ->
        when (effect) {
            is ForwardEffect.Forwarded -> scope.launch {
                toaster.show(
                    effect.message(),
                    MetoToastKind.Success,
                    MetoToastAction(getString(Res.string.chat_forward_open)) {
                        onOpenConversation(effect.conversationId)
                    },
                )
                onClose()
            }
            is ForwardEffect.ShowMessageError, is ForwardEffect.ShowListError -> scope.launch {
                toastState.show(effect.message(), MetoToastKind.Error)
            }
        }
    }

    ForwardMessagesScreen(state = state, toastState = toastState, onAction = onAction)
}

/**
 * The sheet itself, in the contacts sheets' language: a title with a quieter subtitle that says a
 * tap sends at once, the search box, the offline banner, and the chats as tiles — kept to the form
 * width on wide screens, with the feedback drawn over the sheet's bottom edge.
 */
@OptIn(FlowPreview::class)
@Composable
internal fun ForwardMessagesScreen(
    state: ForwardUiState,
    toastState: MetoToastState,
    onAction: (ForwardAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val searchState = rememberTextFieldState()
    val listState = rememberLazyListState()
    val keyboard = LocalSoftwareKeyboardController.current
    val dismissKeyboard = rememberKeyboardDismisser()

    // The keystrokes stay in the text field (R-PERF-10): the ViewModel hears one query per pause,
    // and that query is what the server searches for.
    LaunchedEffect(searchState) {
        snapshotFlow { searchState.text.toString() }
            .map(MetoUserSearch::normalize)
            .distinctUntilChanged()
            .debounce(MetoUserSearch.DEBOUNCE_MILLIS.milliseconds)
            .collect { query -> onAction(ForwardAction.QueryChanged(query)) }
    }
    // A new term answers from the top, however far the previous list was scrolled.
    LaunchedEffect(state.query) { listState.scrollToItem(0) }

    Box(modifier = modifier.fillMaxWidth().fillMaxHeight(SHEET_HEIGHT_FRACTION)) {
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxHeight()
                .widthIn(max = MetoSpacing.formMaxWidth)
                .fillMaxWidth()
                .padding(horizontal = MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs)) {
                Text(text = stringResource(Res.string.chat_forward_title), style = MaterialTheme.typography.titleLarge)
                Text(
                    text = stringResource(Res.string.chat_forward_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OfflineBanner(isOffline = state.isOffline)
            ForwardSearchField(
                state = searchState,
                onSearch = { dismissKeyboard() },
                onClear = { searchState.clearText() },
            )
            ForwardTargetList(
                state = state,
                listState = listState,
                onAction = onAction,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        }
        MetoToastHost(
            state = toastState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.xl),
        )
    }
}

/** The chats to pick from: placeholders while the first page loads, an empty state, or the tiles. */
@Composable
private fun ForwardTargetList(
    state: ForwardUiState,
    listState: LazyListState,
    onAction: (ForwardAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    LoadMoreNearEnd(
        listState = listState,
        canLoadMore = state.canLoadMore && !state.isLoading,
        status = state.loadMoreStatus,
        onLoadMore = { onAction(ForwardAction.LoadMore) },
    )
    // A page shorter than the sheet has no end to scroll to, so it asks for the next one itself —
    // a chat list trimmed to what fits would otherwise never grow (R-PAGE-5, R-PAGE-6).
    LaunchedEffect(state.targets.size, state.canLoadMore, state.loadMoreStatus, state.isLoading) {
        if (!state.isLoading &&
            state.canLoadMore &&
            state.loadMoreStatus == LoadMoreStatus.Idle &&
            state.targets.size < LOAD_MORE_THRESHOLD
        ) {
            onAction(ForwardAction.LoadMore)
        }
    }
    // Dragging the chats puts the search keyboard away (iOS, the platform's own gesture).
    LazyColumn(
        modifier = modifier.dismissKeyboardOnDrag(),
        state = listState,
        contentPadding = PaddingValues(bottom = MetoSpacing.xl),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        when {
            state.isLoading && state.targets.isEmpty() -> items(
                count = PLACEHOLDER_COUNT,
                key = { index -> "forward_placeholder_$index" },
                contentType = { CONTENT_TYPE_PLACEHOLDER },
            ) {
                UserTilePlaceholder()
            }

            // A term the server could not answer is not "no chats match": the retry says so
            // (R-PAGE-8). Offline this is never reached — the stored pages answered.
            state.isSearchFailed -> item(key = KEY_FOOTER, contentType = CONTENT_TYPE_FOOTER) {
                LoadMoreFooter(
                    status = LoadMoreStatus.Failed,
                    onRetry = { onAction(ForwardAction.RetryLoadMore) },
                )
            }

            state.targets.isEmpty() -> item(key = KEY_EMPTY, contentType = CONTENT_TYPE_EMPTY) {
                ForwardEmptyState(hasQuery = state.query.isNotBlank(), isOffline = state.isOffline)
            }

            else -> {
                items(
                    items = state.targets,
                    key = { it.conversationId },
                    contentType = { CONTENT_TYPE_TARGET },
                ) { target ->
                    ForwardTargetRow(
                        target = target,
                        isForwarding = state.forwardingTargetId == target.conversationId,
                        // One tap forwards, so the whole list waits for the one that is running.
                        enabled = !state.isForwarding,
                        onSelect = { title -> onAction(ForwardAction.SelectTarget(target.conversationId, title)) },
                    )
                }
                if (state.loadMoreStatus != LoadMoreStatus.Idle) {
                    item(key = KEY_FOOTER, contentType = CONTENT_TYPE_FOOTER) {
                        LoadMoreFooter(
                            status = state.loadMoreStatus,
                            onRetry = { onAction(ForwardAction.RetryLoadMore) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * One chat to forward into, as the app's tile (R-COMP-47): the peer's avatar or the group's photo
 * (the groups glyph while it has none), the name with the handle or the member count under it, and
 * the forward arrow — a spinner in its place while this very chat is being forwarded into.
 */
@Composable
private fun ForwardTargetRow(
    target: ForwardTargetUi,
    isForwarding: Boolean,
    enabled: Boolean,
    onSelect: (title: String) -> Unit,
) {
    // The row words what the data cannot: an untitled group, and a count of one or of many.
    val title = if (target.isGroup && target.title.isBlank()) {
        stringResource(Res.string.chat_group_untitled)
    } else {
        target.title
    }
    val supportingText = if (target.isGroup) {
        if (target.memberCount == 1) {
            stringResource(Res.string.chat_group_member_count_one)
        } else {
            stringResource(Res.string.chat_group_member_count_many, target.memberCount)
        }
    } else {
        target.handle
    }
    // An archived chat is not in the list under the search box, so the row says where it came from.
    val archivedSupporting = stringResource(Res.string.chat_forward_archived)
    val secondLine = when {
        supportingText != null && target.isArchived ->
            stringResource(Res.string.chat_forward_archived_supporting, supportingText)
        target.isArchived -> archivedSupporting
        else -> supportingText
    }
    MetoSettingTile(
        title = title,
        // The tap sends: it carries the name the row shows, which is what the confirmation says.
        onClick = { onSelect(title) },
        supportingText = secondLine,
        enabled = enabled,
        leading = {
            MetoAvatar(
                imageUrl = target.avatarUrl,
                contentDescription = null,
                size = MetoSpacing.touchTarget,
                imageSource = target.photoPath?.let(MediaSource::Remote),
                groupId = target.conversationId.takeIf { target.isGroup },
                placeholderPainter = if (target.isGroup) painterResource(MetoIcons.Groups) else null,
            )
        },
        trailing = {
            if (isForwarding) {
                CircularProgressIndicator(modifier = Modifier.size(ProgressSize), strokeWidth = ProgressStroke)
            } else {
                Icon(
                    painter = painterResource(MetoIcons.Forward),
                    // The tile is the button and names the chat; the arrow only shows the action.
                    contentDescription = null,
                    modifier = Modifier.size(ForwardIconSize),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}

/** What an empty list means: no chats to forward into yet, or none that answer the term. */
@Composable
private fun ForwardEmptyState(hasQuery: Boolean, isOffline: Boolean) {
    val title = if (hasQuery) {
        stringResource(Res.string.chat_forward_no_results)
    } else {
        stringResource(Res.string.chat_forward_empty)
    }
    val hint = when {
        // Offline only the pages on the device could be searched, and saying "no chats found" for
        // that would be a claim the user cannot see behind (§8.8).
        hasQuery && isOffline -> stringResource(Res.string.chat_forward_search_on_device)
        hasQuery -> stringResource(Res.string.chat_forward_no_match_hint)
        else -> stringResource(Res.string.chat_forward_empty_hint)
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = MetoSpacing.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm, Alignment.CenterVertically),
    ) {
        Icon(
            painter = painterResource(MetoIcons.ChatBubble),
            contentDescription = null,
            modifier = Modifier.size(EmptyIconSize),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(text = title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(
            text = hint,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * The picker's search box: the keystrokes stay here, the ViewModel hears the term the typing
 * settled on, and the round X empties it (R-PERF-10).
 */
@Composable
private fun ForwardSearchField(state: TextFieldState, onSearch: () -> Unit, onClear: () -> Unit) {
    val hasText by remember(state) { derivedStateOf { state.text.isNotEmpty() } }
    MetoTextField(
        state = state,
        label = stringResource(Res.string.chat_forward_search_placeholder),
        modifier = Modifier.fillMaxWidth(),
        leadingIcon = MetoIcons.Search,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        onKeyboardAction = { onSearch() },
        trailingIcon = if (hasText) {
            {
                IconButton(onClick = onClear) {
                    Icon(
                        painter = painterResource(MetoIcons.Cancel),
                        contentDescription = stringResource(Res.string.chat_search_clear),
                    )
                }
            }
        } else {
            null
        },
    )
}
