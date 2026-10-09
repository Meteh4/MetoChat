package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoShimmer
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.paging.LoadMoreFooter
import com.metoly.metochat.core.ui.paging.LoadMoreNearEnd
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.feature.chat.impl.ui.audio.AudioPlayback
import com.metoly.metochat.feature.chat.impl.ui.model.ChatItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.DaySeparatorUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import kotlinx.collections.immutable.ImmutableList

private const val KEY_TYPING = "typing"
private const val KEY_LOADING_OLDER = "loading_older"
private const val CONTENT_TYPE_MINE = "mine"
private const val CONTENT_TYPE_PEER = "peer"
private const val CONTENT_TYPE_DAY = "day"
private const val CONTENT_TYPE_TYPING = "typing"
private const val CONTENT_TYPE_LOADING = "loading"

/** Rows are reused only between bubbles of the same side and kind (similar layouts). */
private fun ChatItemUi.contentType(): String = when (this) {
    is MessageItemUi -> (if (isMine) CONTENT_TYPE_MINE else CONTENT_TYPE_PEER) + ":" + body.kindName() + (if (reply != null) ":reply" else "")
    is DaySeparatorUi -> CONTENT_TYPE_DAY
}

private fun MessageBodyUi.kindName(): String = when (this) {
    is MessageBodyUi.Text -> "text"
    is MessageBodyUi.Images -> "images"
    is MessageBodyUi.Video -> "video"
    is MessageBodyUi.Audio -> "audio"
    is MessageBodyUi.AudioFile -> "audio_file"
    is MessageBodyUi.Document -> "document"
    is MessageBodyUi.Location -> "location"
    MessageBodyUi.Unsupported -> "unsupported"
    MessageBodyUi.Deleted -> "deleted"
}

/**
 * The conversation, newest at the bottom (`reverseLayout`, index 0 = newest). Rows are keyed, so
 * a new message composes one row and leaves the others untouched (PROJECT_RULES §12.3).
 */
@Composable
internal fun MessageList(
    items: ImmutableList<ChatItemUi>,
    isPeerTyping: Boolean,
    canLoadOlder: Boolean,
    loadOlderStatus: LoadMoreStatus,
    listState: LazyListState,
    onLoadOlder: () -> Unit,
    onRetryLoadOlder: () -> Unit,
    callbacks: MessageCallbacks,
    playback: AudioPlayback,
    openingDocumentKey: String?,
    peerName: String,
    highlightedKey: String?,
    modifier: Modifier = Modifier,
) {
    AutoScrollToNewest(items = items, isPeerTyping = isPeerTyping, listState = listState)
    // Index 0 is the newest message, so the end of the list is the oldest loaded one.
    LoadMoreNearEnd(
        listState = listState,
        canLoadMore = canLoadOlder,
        status = loadOlderStatus,
        onLoadMore = onLoadOlder,
    )

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        state = listState,
        reverseLayout = true,
        contentPadding = PaddingValues(horizontal = MetoSpacing.lg, vertical = MetoSpacing.sm),
    ) {
        if (isPeerTyping) {
            item(key = KEY_TYPING, contentType = CONTENT_TYPE_TYPING) {
                TypingIndicator(modifier = Modifier.animateItem())
            }
        }
        items(items = items, key = { it.key }, contentType = { it.contentType() }) { item ->
            when (item) {
                is MessageItemUi -> MessageBubble(
                    message = item,
                    peerName = peerName,
                    isHighlighted = item.key == highlightedKey,
                    callbacks = callbacks,
                    playback = playback,
                    isOpeningDocument = item.key == openingDocumentKey,
                    modifier = Modifier.animateItem(),
                )
                is DaySeparatorUi -> DaySeparator(separator = item, modifier = Modifier.animateItem())
            }
        }
        if (loadOlderStatus != LoadMoreStatus.Idle) {
            item(key = KEY_LOADING_OLDER, contentType = CONTENT_TYPE_LOADING) {
                LoadMoreFooter(status = loadOlderStatus, onRetry = onRetryLoadOlder)
            }
        }
    }
}

/**
 * Follows the conversation: when a new message or the typing bubble appears and the user was at
 * the bottom, or the new message is their own, scrolls to it. Otherwise the position is kept, so
 * reading older messages is never interrupted.
 *
 * The list keeps its first visible row when a row is inserted below it, so "was at the bottom"
 * means index 0 before the new row is laid out, or 1 after.
 */
@Composable
private fun AutoScrollToNewest(items: ImmutableList<ChatItemUi>, isPeerTyping: Boolean, listState: LazyListState) {
    val newest = items.firstOrNull()
    val newestKey = newest?.key
    val isOwnMessage = (newest as? MessageItemUi)?.isMine == true
    LaunchedEffect(newestKey) {
        if (newestKey != null && (isOwnMessage || listState.firstVisibleItemIndex <= 1)) {
            listState.animateScrollToItem(0)
        }
    }
    LaunchedEffect(isPeerTyping) {
        if (isPeerTyping && listState.firstVisibleItemIndex <= 1) listState.animateScrollToItem(0)
    }
}

/** Placeholder bubbles while the first page loads. */
@Composable
internal fun MessageListPlaceholder(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(MetoSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm, Alignment.Bottom),
    ) {
        PlaceholderWidths.forEachIndexed { index, fraction ->
            val isMine = index % 2 == 1
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = if (isMine) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                MetoShimmer(
                    modifier = Modifier.fillMaxWidth(fraction).height(PlaceholderHeight),
                    shape = MaterialTheme.shapes.large,
                )
            }
        }
    }
}

private val PlaceholderWidths = listOf(0.55f, 0.4f, 0.7f, 0.35f, 0.6f, 0.45f)
private val PlaceholderHeight = 40.dp
