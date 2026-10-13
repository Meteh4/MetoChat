package com.metoly.metochat.feature.chat.impl.ui.starred

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.MetoLoadingIndicator
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_navigate_back
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_attachment
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_empty
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_load_failed
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_retry
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_title
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

/** Loads the view model and shows the starred messages; tapping one opens its conversation. */
@Composable
internal fun StarredMessagesDestination(
    onBack: () -> Unit,
    onOpenConversation: (conversationId: String) -> Unit,
    viewModel: StarredMessagesViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    StarredMessagesScreen(
        state = state,
        onAction = viewModel::onAction,
        onBack = onBack,
        onOpenConversation = onOpenConversation,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StarredMessagesScreen(
    state: StarredMessagesUi,
    onAction: (StarredMessagesAction) -> Unit,
    onBack: () -> Unit,
    onOpenConversation: (conversationId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(Res.string.chat_starred_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(MetoIcons.ArrowBack),
                            contentDescription = stringResource(Res.string.chat_navigate_back),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            when {
                state.items.isNotEmpty() -> StarredList(state, onAction, onOpenConversation)
                // The whole area is waiting: the morphing indicator, not a small spinner.
                state.isLoading -> MetoLoadingIndicator(modifier = Modifier.align(Alignment.Center))
                state.hasFailed -> StarredMessage(
                    text = stringResource(Res.string.chat_starred_load_failed),
                    action = { onAction(StarredMessagesAction.Retry) },
                )
                else -> StarredMessage(text = stringResource(Res.string.chat_starred_empty))
            }
        }
    }
}

@Composable
private fun StarredList(
    state: StarredMessagesUi,
    onAction: (StarredMessagesAction) -> Unit,
    onOpenConversation: (conversationId: String) -> Unit,
) {
    val listState = rememberLazyListState()
    // Asks for the next page a few rows before the end, so scrolling never stops at a gap.
    val nearEnd by remember(state.items.size) {
        derivedStateOf { (listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= state.items.size - PrefetchDistance }
    }
    LaunchedEffect(nearEnd, state.canLoadMore, state.isLoading, state.hasFailed) {
        if (nearEnd && state.canLoadMore && !state.isLoading && !state.hasFailed) onAction(StarredMessagesAction.LoadMore)
    }
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        items(state.items, key = { it.messageId }) { item ->
            StarredRow(item = item, onClick = { onOpenConversation(item.conversationId) })
        }
        if (state.hasFailed) {
            item { TextButton(onClick = { onAction(StarredMessagesAction.Retry) }) { Text(stringResource(Res.string.chat_starred_retry)) } }
        } else if (state.isLoading) {
            item { CircularProgressIndicator(modifier = Modifier.fillMaxWidth().padding(MetoSpacing.md)) }
        }
    }
}

@Composable
private fun StarredRow(item: StarredMessageUi, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = {
            Icon(painter = painterResource(MetoIcons.Star), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        },
        headlineContent = {
            Text(
                text = item.text ?: stringResource(Res.string.chat_starred_attachment),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        supportingContent = { Text(text = formatSentAt(item.sentAt)) },
    )
}

@Composable
private fun StarredMessage(text: String, action: (() -> Unit)? = null) {
    Column(
        modifier = Modifier.fillMaxSize().padding(MetoSpacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(text = text, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
        if (action != null) {
            TextButton(onClick = action) { Text(stringResource(Res.string.chat_starred_retry)) }
        }
    }
}

/** Local date and time, e.g. "2026-10-10 14:05"; the list is short, so no locale formatting is needed. */
internal fun formatSentAt(sentAt: Instant): String {
    val local = sentAt.toLocalDateTime(TimeZone.currentSystemDefault())
    return "${local.date} ${local.hour.toString().padStart(2, '0')}:${local.minute.toString().padStart(2, '0')}"
}

private const val PrefetchDistance = 3
