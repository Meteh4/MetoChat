package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.ui.paging.LoadMoreFooter
import com.metoly.metochat.core.ui.paging.LoadMoreNearEnd
import com.metoly.metochat.core.ui.time.asString
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_search_empty
import com.metoly.metochat.feature.chat.impl.resources.chat_search_failed
import com.metoly.metochat.feature.chat.impl.resources.chat_search_hint
import com.metoly.metochat.feature.chat.impl.resources.chat_search_no_text
import com.metoly.metochat.feature.chat.impl.resources.chat_search_offline
import com.metoly.metochat.feature.chat.impl.resources.chat_search_retry
import com.metoly.metochat.feature.chat.impl.ui.ChatSearchResultUi
import com.metoly.metochat.feature.chat.impl.ui.ChatSearchUi
import org.jetbrains.compose.resources.stringResource

/**
 * The matches of the chat search, newest first, in place of the messages: the text with the term
 * highlighted, and who wrote it, when. Tapping one opens it in the chat.
 *
 * @param topInset the height of the search bar floating over the list; read while laying out, so
 *   measuring the bar does not recompose the screen.
 */
@Composable
internal fun ChatSearchResults(
    state: ChatSearchUi,
    listState: LazyListState,
    onOpenResult: (messageId: String) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    topInset: () -> Dp = { 0.dp },
) {
    val contentPadding = remember(topInset) { SearchListPadding(topInset) }
    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(modifier = Modifier.fillMaxSize(), state = listState, contentPadding = contentPadding) {
            items(items = state.results, key = { it.messageId }) { result ->
                ChatSearchResultRow(
                    result = result,
                    query = state.query,
                    onClick = { onOpenResult(result.messageId) },
                )
            }
            if (state.results.isNotEmpty()) {
                item { LoadMoreFooter(status = state.loadMoreStatus, onRetry = onRetry) }
            }
        }
        if (state.results.isEmpty()) {
            SearchPlaceholder(
                query = state.query,
                isSearching = state.isSearching,
                isLoaded = state.isLoaded,
                failure = state.failure,
                onRetry = onRetry,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
    if (state.results.isNotEmpty()) {
        // Asks for the next page a few rows before the end, so scrolling never stops at a gap.
        LoadMoreNearEnd(
            listState = listState,
            canLoadMore = state.hasMore,
            status = state.loadMoreStatus,
            onLoadMore = onLoadMore,
        )
    }
}

/** What the results area shows while there is nothing to list. */
@Composable
private fun SearchPlaceholder(
    query: String,
    isSearching: Boolean,
    isLoaded: Boolean,
    failure: MessageError?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        when {
            // Nothing typed yet: the bar is waiting for a term.
            query.isEmpty() -> SearchMessage(stringResource(Res.string.chat_search_hint))
            isSearching || !isLoaded -> CircularProgressIndicator()
            failure != null -> Column(
                modifier = Modifier.padding(MetoSpacing.lg),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
            ) {
                SearchMessage(
                    text = stringResource(
                        if (failure == MessageError.Network) Res.string.chat_search_offline else Res.string.chat_search_failed,
                    ),
                )
                TextButton(onClick = onRetry) { Text(stringResource(Res.string.chat_search_retry)) }
            }
            else -> SearchMessage(stringResource(Res.string.chat_search_empty))
        }
    }
}

@Composable
private fun SearchMessage(text: String) {
    Text(
        text = text,
        modifier = Modifier.fillMaxWidth().padding(MetoSpacing.lg),
        textAlign = TextAlign.Center,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** One match: the text with the term highlighted, and who wrote it, when. */
@Composable
private fun ChatSearchResultRow(result: ChatSearchResultUi, query: String, onClick: () -> Unit) {
    val day = result.day.asString()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
    ) {
        Text(
            text = highlighted(text = result.text ?: stringResource(Res.string.chat_search_no_text), query = query),
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = listOfNotNull(result.senderName, "$day ${result.time}").joinToString(separator = " · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** [text] with every occurrence of [query] tinted, so a match is visible in a long message. */
@Composable
private fun highlighted(text: String, query: String): AnnotatedString {
    val highlight = MaterialTheme.colorScheme.primary
    return remember(text, query, highlight) {
        if (query.isEmpty()) return@remember AnnotatedString(text)
        val style = SpanStyle(color = highlight, fontWeight = FontWeight.SemiBold)
        buildAnnotatedString {
            var index = 0
            while (index < text.length) {
                val match = text.indexOf(query, startIndex = index, ignoreCase = true)
                if (match < 0) {
                    append(text, index, text.length)
                    break
                }
                append(text, index, match)
                withStyle(style) { append(text, match, match + query.length) }
                index = match + query.length
            }
        }
    }
}

/**
 * The list's padding, plus [topInset] for the search bar floating over its first rows. Read only
 * while the list measures, so measuring the bar relays the list out without recomposing it.
 */
@Stable
private class SearchListPadding(private val topInset: () -> Dp) : PaddingValues {
    override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp = MetoSpacing.lg
    override fun calculateTopPadding(): Dp = MetoSpacing.lg + topInset()
    override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp = MetoSpacing.lg
    override fun calculateBottomPadding(): Dp = MetoSpacing.xl
}
