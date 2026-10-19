@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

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
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoShimmer
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.paging.LoadMoreFooter
import com.metoly.metochat.core.ui.paging.LoadMoreNearEnd
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.feature.chat.impl.ui.audio.AudioPlayback
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloads
import com.metoly.metochat.feature.chat.impl.ui.model.ChatItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.DaySeparatorUi
import com.metoly.metochat.feature.chat.impl.ui.model.GroupEventItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter

private const val KEY_TYPING = "typing"
private const val KEY_LOADING_OLDER = "loading_older"

// Integer content types avoid constructing concatenated strings as LazyColumn queries row types.
private const val CONTENT_TYPE_DAY = 0
private const val CONTENT_TYPE_TYPING = 1
private const val CONTENT_TYPE_LOADING = 2
private const val CONTENT_TYPE_MESSAGE_BASE = 3
private const val MESSAGE_BODY_KIND_COUNT = 12
private const val MESSAGE_SIDE_VARIANTS = 2
private const val MESSAGE_REPLY_VARIANTS = 2
private const val CONTENT_TYPE_GROUP_EVENT = CONTENT_TYPE_MESSAGE_BASE +
    MESSAGE_BODY_KIND_COUNT * MESSAGE_SIDE_VARIANTS * MESSAGE_REPLY_VARIANTS

/** Rows are reused only between bubbles of the same side and kind (similar layouts). */
internal fun ChatItemUi.contentType(): Int = when (this) {
    is MessageItemUi -> CONTENT_TYPE_MESSAGE_BASE +
        (if (isMine) MESSAGE_BODY_KIND_COUNT * MESSAGE_REPLY_VARIANTS else 0) +
        body.kindIndex() * MESSAGE_REPLY_VARIANTS +
        (if (reply != null) 1 else 0)
    is DaySeparatorUi -> CONTENT_TYPE_DAY
    is GroupEventItemUi -> CONTENT_TYPE_GROUP_EVENT
}

private fun MessageBodyUi.kindIndex(): Int = when (this) {
    is MessageBodyUi.Text -> 0
    is MessageBodyUi.Images -> 1
    is MessageBodyUi.Video -> 2
    is MessageBodyUi.Audio -> 3
    is MessageBodyUi.AudioFile -> 4
    is MessageBodyUi.Document -> 5
    is MessageBodyUi.Location -> 6
    is MessageBodyUi.Sticker -> 7
    is MessageBodyUi.Poll -> 8
    is MessageBodyUi.System -> 11
    MessageBodyUi.Unsupported -> 9
    MessageBodyUi.Deleted -> 10
}

/**
 * Inserted, removed and moved rows animate their placement and fade out, but **do not fade in**.
 * A row that appears while the list scrolls to it (`animateScrollToItem(0)` after sending) can
 * keep the alpha of its fade-in at 0 and stay invisible, leaving an empty gap until it is
 * recomposed. New rows are introduced by the scroll that brings them into view instead.
 */
private fun LazyItemScope.rowAnimation(): Modifier = Modifier.animateItem(fadeInSpec = null)

/**
 * The newest message the list has already followed (or shown on opening). It is saved with the
 * screen (hoisted out of [MessageList], which leaves composition while the chat loads), so coming
 * back to the chat (from the media viewer, another app, a configuration change) keeps the reading
 * position instead of treating the newest message as a new one and jumping to it.
 *
 * Not snapshot state: it is read and written only by [AutoScrollToNewest]'s effect.
 */
@Stable
internal class MessageListFollowState(var followedKey: String? = null) {

    companion object {
        val Saver: Saver<MessageListFollowState, String> = Saver(
            save = { it.followedKey },
            restore = { MessageListFollowState(it) },
        )
    }
}

@Composable
internal fun rememberMessageListFollowState(): MessageListFollowState =
    rememberSaveable(saver = MessageListFollowState.Saver) { MessageListFollowState() }

/**
 * The list's padding, plus [topInset] and [bottomInset] for what floats over the list (the top
 * bar and the composer). They are read only while the list measures, so a growing composer
 * relays the list out without recomposing it.
 */
@Stable
@Suppress("unused") // PaddingValues contract requires layoutDirection.
private class MessageListPadding(private val topInset: () -> Dp, private val bottomInset: () -> Dp) : PaddingValues {
    override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp = MetoSpacing.lg
    override fun calculateTopPadding(): Dp = MetoSpacing.sm + topInset()
    override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp = MetoSpacing.lg
    override fun calculateBottomPadding(): Dp = MetoSpacing.sm + bottomInset()
}

/**
 * The conversation, newest at the bottom (`reverseLayout`, index 0 = newest). Rows are keyed, so
 * a new message composes one row and leaves the others untouched (PROJECT_RULES §12.3).
 *
 * @param topInset The height of what floats over the top of the list, e.g., the top bar.
 * @param bottomInset The height of what floats over the bottom of the list, e.g., the composer.
 */
@Composable
internal fun MessageList(
    items: ImmutableList<ChatItemUi>,
    isPeerTyping: Boolean,
    canLoadOlder: Boolean,
    loadOlderStatus: LoadMoreStatus,
    listState: LazyListState,
    followState: MessageListFollowState,
    onLoadOlder: () -> Unit,
    onRetryLoadOlder: () -> Unit,
    callbacks: MessageCallbacks,
    playback: AudioPlayback,
    downloads: MediaDownloads,
    openingDocumentKey: String?,
    peerName: String,
    highlightedKey: String?,
    selectedMessageKeys: Set<String>,
    modifier: Modifier = Modifier,
    topInset: () -> Dp = { 0.dp },
    bottomInset: () -> Dp = { 0.dp },
) {
    val contentPadding = remember(topInset, bottomInset) { MessageListPadding(topInset, bottomInset) }
    AutoScrollToNewest(items = items, isPeerTyping = isPeerTyping, listState = listState, followState = followState)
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
        contentPadding = contentPadding,
    ) {
        if (isPeerTyping) {
            item(key = KEY_TYPING, contentType = CONTENT_TYPE_TYPING) {
                TypingIndicator(modifier = rowAnimation())
            }
        }
        items(items = items, key = { it.key }, contentType = { it.contentType() }) { item ->
            when (item) {
                is MessageItemUi -> MessageBubble(
                    message = item,
                    peerName = peerName,
                    isHighlighted = item.key == highlightedKey,
                    isSelected = item.key in selectedMessageKeys,
                    isSelectionMode = selectedMessageKeys.isNotEmpty(),
                    callbacks = callbacks,
                    playback = playback,
                    downloads = downloads,
                    listState = listState,
                    isOpeningDocument = item.key == openingDocumentKey,
                    modifier = rowAnimation(),
                )
                is GroupEventItemUi -> GroupEventRow(event = item, modifier = rowAnimation())
                is DaySeparatorUi -> DaySeparator(separator = item, modifier = rowAnimation())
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
 * the bottom, or the new message is their own, scrolls to it. Otherwise, the position is kept, so
 * reading older messages is never interrupted.
 *
 * Only a **change** of the newest message counts ([followState] remembers the last one, also
 * while the chat is out of composition). When the chat is opened, or shown again after the media
 * viewer or another app, the list stays where the user left it.
 *
 * The list keeps its first visible row when a row is inserted below it, so "was at the bottom"
 * means index 0 before the new row is laid out, or 1 after.
 */
@Composable
private fun AutoScrollToNewest(
    items: ImmutableList<ChatItemUi>,
    isPeerTyping: Boolean,
    listState: LazyListState,
    followState: MessageListFollowState,
) {
    val newest = items.firstOrNull()
    val newestKey = newest?.key
    val isOwnMessage = when (newest) {
        is MessageItemUi -> newest.isMine
        is GroupEventItemUi -> newest.isMine
        else -> false
    }
    LaunchedEffect(newestKey) {
        // An empty list (still loading, or cleared) keeps the last followed message.
        if (newestKey == null) return@LaunchedEffect
        val previousKey = followState.followedKey
        followState.followedKey = newestKey
        if (previousKey == null || previousKey == newestKey) return@LaunchedEffect
        if (isOwnMessage) {
            // Instant, not animated: an animated scroll races with the placement animation of the row
            // it reveals, which can leave that row empty until the next scroll.
            listState.scrollToItem(0)
        } else if (listState.firstVisibleItemIndex <= 1) {
            listState.animateScrollToItem(0)
        }
    }
    val currentIsPeerTyping by rememberUpdatedState(isPeerTyping)
    LaunchedEffect(listState) {
        // Skips the value on entering composition: only the bubble appearing now is followed.
        snapshotFlow { currentIsPeerTyping }
            .drop(1)
            .filter { it }
            .collect { if (listState.firstVisibleItemIndex <= 1) listState.animateScrollToItem(0) }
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
