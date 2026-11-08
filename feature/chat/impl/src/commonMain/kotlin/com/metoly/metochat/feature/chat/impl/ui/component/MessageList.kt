@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoShimmer
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.designsystem.theme.rememberMetoReduceMotion
import com.metoly.metochat.core.designsystem.keyboard.dismissKeyboardOnDrag
import com.metoly.metochat.core.ui.paging.LoadMoreFooter
import com.metoly.metochat.core.ui.paging.LoadMoreNearEnd
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_new_messages
import com.metoly.metochat.feature.chat.impl.ui.audio.AudioPlayback
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloads
import com.metoly.metochat.feature.chat.impl.ui.model.ChatItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.DaySeparatorUi
import com.metoly.metochat.feature.chat.impl.ui.model.GroupEventItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageActionsUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageDeletionAnimationUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageStatusUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

private const val KEY_TYPING = "typing"
private const val KEY_LOADING_OLDER = "loading_older"
private val REPEATABLE_ARRIVAL_KEYS = setOf(KEY_TYPING)

/** The line between what the reader has seen and what arrived while they were further up. */
private const val KEY_NEW_MESSAGES = "new-messages"

// Integer content types avoid constructing concatenated strings as LazyColumn queries row types.
private const val CONTENT_TYPE_DAY = 0
private const val CONTENT_TYPE_TYPING = 1
private const val CONTENT_TYPE_LOADING = 2
private const val CONTENT_TYPE_MESSAGE_BASE = 3
// Indices 0..13 include the sealed-message layout (13); keep side/reply ranges disjoint.
private const val MESSAGE_BODY_KIND_COUNT = 14
private const val MESSAGE_SIDE_VARIANTS = 2
private const val MESSAGE_REPLY_VARIANTS = 2
private const val CONTENT_TYPE_GROUP_EVENT = CONTENT_TYPE_MESSAGE_BASE +
    MESSAGE_BODY_KIND_COUNT * MESSAGE_SIDE_VARIANTS * MESSAGE_REPLY_VARIANTS

/** Past every message variant, like the other rows that are not bubbles. */
private const val CONTENT_TYPE_NEW_MESSAGES = CONTENT_TYPE_GROUP_EVENT + 1

/** Rows are reused only between bubbles of the same side and kind (similar layouts). */
internal fun ChatItemUi.contentType(): Int = when (this) {
    is MessageItemUi -> CONTENT_TYPE_MESSAGE_BASE +
        (if (isMine) MESSAGE_BODY_KIND_COUNT * MESSAGE_REPLY_VARIANTS else 0) +
        body.kindIndex() * MESSAGE_REPLY_VARIANTS +
        (if (reply != null) 1 else 0)
    is DaySeparatorUi -> CONTENT_TYPE_DAY
    is GroupEventItemUi -> CONTENT_TYPE_GROUP_EVENT
}

/**
 * Whether deleting this row pops its bubble (R-MOT-7). A sticker has no bubble to break, and a row
 * that already holds a tombstone has nothing left to burst — it is a bubble that has already gone.
 */
internal fun MessageBodyUi.canPop(): Boolean =
    this !is MessageBodyUi.Sticker && this !is MessageBodyUi.Deleted

/**
 * The deletion-burst layer needs only five facts from each message row. A timeline rebuild for an
 * upload percentage, a read receipt or a presence tick changes none of them, yet it creates brand
 * new `MessageItemUi` objects and would rerun the O(N) `MessageBursts.update` pass for a frame in
 * which nothing burst-relevant changed (F11). The mapper's owner/revision token proves in O(1) that
 * these facts are unchanged on content-only frames; unversioned callers retain the structural
 * fallback. Keeping one instance lets the `LaunchedEffect` below keep its previous pass.
 */
internal class BurstRows {
    private var items: List<ChatItemUi>? = null
    private var owner: String? = null
    private var revision: Long? = null
    private var rows: List<BurstRow> = emptyList()

    /** The same list instance while the burst-relevant facts are unchanged. */
    fun of(items: List<ChatItemUi>, owner: String = "", revision: Long? = null): List<BurstRow> {
        if (items === this.items) {
            this.owner = owner
            this.revision = revision
            return rows
        }
        if (revision != null && owner == this.owner && revision == this.revision) {
            this.items = items
            return rows
        }
        // Compare the facts straight against the cached rows first. Building `next` for an upload
        // tick, reaction or read receipt allocated N BurstRow objects (and a list) only to compare
        // them and throw them away; the check below allocates nothing (F11).
        if (itemsHaveSameBurstFacts(items, rows)) {
            this.items = items
            this.owner = owner
            this.revision = revision
            return rows
        }
        val next = burstRowsOf(items)
        this.items = items
        this.owner = owner
        this.revision = revision
        rows = next
        return next
    }
}

/**
 * Whether [items] still describes exactly [rows] without materialising a single [BurstRow]: the
 * same message rows, in the same order, with the same five facts the burst layer reads. Non-message
 * rows are skipped here exactly as [burstRowsOf] skips them. A timeline rebuilt for an upload
 * percentage, a formatted time or a read receipt changes none of these facts.
 */
internal fun itemsHaveSameBurstFacts(items: List<ChatItemUi>, rows: List<BurstRow>): Boolean {
    var index = 0
    for (item in items) {
        val message = item as? MessageItemUi ?: continue
        if (index >= rows.size) return false
        val row = rows[index++]
        if (row.key != message.key ||
            row.poppable != message.body.canPop() ||
            row.isMine != message.isMine ||
            row.isDeleted != (message.body is MessageBodyUi.Deleted) ||
            row.sending != (message.status == MessageStatusUi.Sending)
        ) return false
    }
    return index == rows.size
}

/**
 * The ordered row keys the arrival bookkeeping reads, kept as one instance while the keys stay the
 * same (F11). A reaction, read receipt, edit or upload tick rebuilds every [ChatItemUi], so
 * `remember(items, isPeerTyping)` paid an O(N) deep data-class equality pass and then allocated a
 * fresh N-entry `ArrayList` on each of those frames. The mapper's owner/revision token proves in
 * O(1) that content-only frames keep the same key sequence; unversioned callers retain the
 * allocation-free structural fallback. This lets `MessageArrivals.publish` take its identity fast
 * path instead of comparing all N strings again. The typing row is overlaid as a small frame
 * wrapper, so its appearance/disappearance does not copy the timeline's N keys.
 */
internal class RowKeys {
    private var items: List<ChatItemUi>? = null
    private var owner: String? = null
    private var revision: Long? = null
    private var rowKeys: List<String> = emptyList()
    private var frame: ArrivalKeyFrame? = null

    /** Reuses the timeline key list; toggling typing creates only a small frame wrapper. */
    fun of(
        items: List<ChatItemUi>,
        isPeerTyping: Boolean,
        owner: String = "",
        revision: Long? = null,
    ): List<String> {
        val rowKeysAreCurrent = when {
            items === this.items -> true
            revision != null && owner == this.owner && revision == this.revision -> true
            else -> itemsHaveSameItemKeys(items, rowKeys)
        }
        if (!rowKeysAreCurrent) {
            rowKeys = ArrayList<String>(items.size).also { keys -> items.forEach { keys.add(it.key) } }
        }
        this.items = items
        this.owner = owner
        this.revision = revision

        val previousFrame = frame
        if (previousFrame != null && previousFrame.rowKeys === rowKeys &&
            previousFrame.owner == owner && previousFrame.hasTypingRow == isPeerTyping
        ) return previousFrame
        return ArrivalKeyFrame(
            rowKeys = rowKeys,
            owner = owner,
            hasTypingRow = isPeerTyping,
            typingKey = KEY_TYPING,
        ).also { frame = it }
    }
}

/** Whether [items] still carries the cached timeline keys, without constructing a row list. */
/** Whether [items] still carries exactly [keys], without constructing a collection. */
internal fun itemsHaveSameItemKeys(items: List<ChatItemUi>, keys: List<String>): Boolean {
    if (items.size != keys.size) return false
    for (index in items.indices) if (items[index].key != keys[index]) return false
    return true
}

/** Only message rows can pop; separators and group events never had a bubble. */
internal fun burstRowsOf(items: List<ChatItemUi>): List<BurstRow> =
    items.mapNotNull { item ->
        (item as? MessageItemUi)?.let {
            BurstRow(
                key = it.key,
                poppable = it.body.canPop(),
                isMine = it.isMine,
                isDeleted = it.body is MessageBodyUi.Deleted,
                // A sending bubble that goes away was cancelled, not deleted: it goes back to the
                // composer instead of coming apart (P7).
                sending = it.status == MessageStatusUi.Sending,
            )
        }
    }

private fun MessageBodyUi.kindIndex(): Int = when (this) {
    is MessageBodyUi.Text -> if (linkPreview != null) 12 else 0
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
    MessageBodyUi.Encrypted -> 13
}

/** Physical edge an arriving row starts from for its logical side and current layout direction. */
internal fun arrivalStartsFromRight(arrivalSide: ArrivalSide, layoutDirection: LayoutDirection): Boolean =
    (arrivalSide == ArrivalSide.End) == (layoutDirection == LayoutDirection.Ltr)

/** How far below its resting place an arriving row starts before it rises into place. */
private val ArrivalRise = 12.dp

/** How far towards its own edge an arriving row starts before it slides into place (R-MOT-9). */
private val ArrivalShift = 12.dp

/** How small a sent message is when it lands, as if it had just left the composer. */
private const val ARRIVAL_ENTER_SCALE = 0.96f

/** Preserve row fades unless a burst/recall overlay owns the removal of a poppable row. */
internal fun shouldFadeOutMessageRow(canPop: Boolean, deletionPending: Boolean, isSending: Boolean): Boolean =
    !canPop || (!deletionPending && !isSending)

/**
 * Inserted, removed and moved rows animate their placement and (when [fadeOutOnRemoval] is true)
 * fade out, but **do not fade in** through `animateItem`: a row that appears while the list scrolls
 * to it can keep the alpha of its fade-in at 0 and stay invisible, leaving a gap until recomposed.
 *
 * A row that just arrived ([isArrival], see [MessageArrivals]) instead fades in and settles into
 * place through its own animation, exactly once; a row that merely scrolls into view gets
 * neither. The two alpha animations live in nested graphics layers and multiply, which is what
 * should happen when a row is deleted while it is still arriving.
 *
 * The settle has a direction ([arrivalSide]): a message the user just sent comes in from the
 * composer's side, small and from the end edge, so the list says the message *left* the composer
 * rather than appeared out of nothing; a peer's message comes in from the start. Neither travels
 * more than [ArrivalShift] / [ArrivalRise], so nothing enters from outside the viewport.
 */
@Composable
private fun LazyItemScope.rowAnimation(
    motion: MotionScheme,
    reduceMotion: Boolean,
    layoutDirection: LayoutDirection,
    isArrival: Boolean = false,
    arrivalSide: ArrivalSide = ArrivalSide.Start,
    fadeOutOnRemoval: Boolean = true,
): Modifier {
    // An explicit deletion burst or send recall paints the bubble after its row leaves, so that
    // row must not fade underneath the overlay. Ordinary list changes still fade out instead of
    // being mistaken for a deletion; rows the burst layer cannot pop keep their fade as well.
    // The lazy-item modifier is invariant for this row until its removal policy changes.
    val animated = remember(fadeOutOnRemoval) {
        if (fadeOutOnRemoval) {
            Modifier.animateItem(fadeInSpec = null)
        } else {
            Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)
        }
    }
    if (!isArrival) return animated
    // The offset and the transform origin are physical, the side is logical: a sent bubble grows
    // from whichever edge its own side is on in this layout direction.
    val fromRight = arrivalStartsFromRight(arrivalSide, layoutDirection)
    val origin = TransformOrigin(if (fromRight) 1f else 0f, 1f)
    val alpha = remember { Animatable(0f) }
    val settle = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        launch { alpha.animateTo(1f, motion.defaultEffectsSpec<Float>()) }
        if (!reduceMotion) launch { settle.animateTo(1f, motion.defaultSpatialSpec<Float>()) }
    }
    return animated.graphicsLayer {
        this.alpha = alpha.value
        if (reduceMotion) return@graphicsLayer
        // The row grows out of the corner it came from, which reads as arriving rather than
        // being placed.
        transformOrigin = origin
        val travel = 1f - settle.value
        translationX = (if (fromRight) 1f else -1f) * travel * ArrivalShift.toPx()
        translationY = travel * ArrivalRise.toPx()
        // Only a message that left the composer grows: a peer's message is placed, not thrown.
        val scale = if (arrivalSide == ArrivalSide.End) 1f - travel * (1f - ARRIVAL_ENTER_SCALE) else 1f
        scaleX = scale
        scaleY = scale
    }
}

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
 * @param itemIndexOwner the conversation identity for the mapper's row-key revision.
 * @param itemIndexRevision the stable row-key revision, allowing content-only updates to reuse
 *   lazy keys without an O(N) comparison.
 * @param burstRevision the revision of message facts consumed by deletion animation bookkeeping.
 * @param jumpedKey the row the chat just scrolled to: its tint pulses instead of resting (P8).
 * @param unreadDividerIndex the row boundary derived from the screen's shared unread summary;
 *   [showUnreadDivider] marks rows above it when the reader is further up.
 * @param topInset The height of what floats over the top of the list, e.g., the top bar.
 * @param bottomInset The height of what floats over the bottom of the list, e.g., the composer.
 */
@Composable
internal fun MessageList(
    items: ImmutableList<ChatItemUi>,
    itemIndexOwner: String = "",
    itemIndexRevision: Long? = null,
    burstRevision: Long? = null,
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
    messageDeletionAnimations: StateFlow<ImmutableList<MessageDeletionAnimationUi>>,
    onMessageDeletionAnimationConsumed: (Long) -> Unit,
    peerName: String,
    highlightedKey: String?,
    // ImmutableSet: strong skipping compares unstable parameters by identity, so a plain Set
    // rebuilt on every timeline change used to force the whole list to recompose (R-PERF-3).
    selectedMessageKeys: ImmutableSet<String>,
    jumpedKey: String? = null,
    unreadDividerIndex: Int = -1,
    showUnreadDivider: Boolean = false,
    modifier: Modifier = Modifier,
    // The one message whose menu is open; `null` means no bubble hosts a menu (R-NAV-16).
    actions: MessageActionsUi? = null,
    isOffline: Boolean = false,
    topInset: () -> Dp = { 0.dp },
    bottomInset: () -> Dp = { 0.dp },
) {
    val deletionAnimations by messageDeletionAnimations.collectAsStateWithLifecycle()
    val contentPadding = remember(topInset, bottomInset) { MessageListPadding(topInset, bottomInset) }
    // Resolve animation locals once for the list rather than once per composed lazy row (F08).
    val rowMotion = MaterialTheme.motionScheme
    // Reduced motion retains the arrival fade but suppresses its spatial settle.
    val reduceMotion = rememberMetoReduceMotion()
    val layoutDirection = LocalLayoutDirection.current
    AutoScrollToNewest(items = items, isPeerTyping = isPeerTyping, listState = listState, followState = followState)
    // Index 0 is the newest message, so the end of the list is the oldest loaded one.
    LoadMoreNearEnd(
        listState = listState,
        canLoadMore = canLoadOlder,
        status = loadOlderStatus,
        onLoadMore = onLoadOlder,
    )

    // Rows that arrived at the newest edge this frame (a live message or the typing indicator);
    // history pages append at the tail and stay silent. Rows consume the set when they first
    // compose, and the list retires it once laid out so scrolling never replays an arrival.
    // One instance survives every frame whose keys are unchanged, so publish's identity guard skips
    // the O(N) arrival scan (see MessageArrivals) without a deep equality pass over the rows.
    val rowKeys = remember { RowKeys() }
    val rows = rowKeys.of(
        items = items,
        isPeerTyping = isPeerTyping,
        owner = itemIndexOwner,
        revision = itemIndexRevision,
    )
    val arrivals = remember { MessageArrivals() }
    arrivals.publish(rows, repeatableKeys = REPEATABLE_ARRIVAL_KEYS)

    // ChatScreen computes this with the badge count in one cached walk to the shared anchor.
    val unreadIndex = unreadDividerIndex

    // A confirmed deletion pops at the bubble's last bounds (R-MOT-7). Missing keys by themselves
    // say nothing about why a row left (paging, refresh and list resets also remove keys), so only
    // committed delete requests and a real tombstone transition may start a burst. The corner
    // radius comes from the bubble shape, so the pieces tile the bubble rather than its row bounds.
    val bubbleCorner = with(LocalDensity.current) { BubbleCornerRadius.toPx() }
    val bursts = remember(bubbleCorner) { MessageBursts(cornerRadiusPx = bubbleCorner) }
    // A stable provider read from the bubble's layout callback: while nothing is being deleted,
    // every visible bubble can skip its root-coordinate walk on each frame of a scroll.
    val currentDeletionAnimations by rememberUpdatedState(deletionAnimations)
    val shouldTrackBubbleBounds = remember { { currentDeletionAnimations.isNotEmpty() } }
    val deletionKeys = remember(deletionAnimations) {
        deletionAnimations.mapTo(mutableSetOf()) { it.key }
    }
    val onDeletionAnimationConsumed by rememberUpdatedState(onMessageDeletionAnimationConsumed)
    // Only a real change in those five facts, or a new deletion request, needs the O(N) pass.
    // While a deletion is in flight, keep the original keying: its bubble bounds may still arrive
    // from a later layout pass, and every timeline frame must get the chance to consume it. With
    // nothing pending, any transition that could burst or recall a row changes one of the five
    // facts, so the deduplicated rows are enough to wake the pass (F11).
    val burstRows = remember { BurstRows() }
    val burstRowsForItems = burstRows.of(
        items = items,
        owner = itemIndexOwner,
        revision = burstRevision,
    )
    val burstEffectKey: Any = if (deletionAnimations.isEmpty()) burstRowsForItems else items
    LaunchedEffect(burstEffectKey, deletionAnimations) {
        bursts.update(
            rows = burstRowsForItems,
            deletionAnimations = deletionAnimations,
        ).forEach(onDeletionAnimationConsumed)
    }

    // Dragging the messages puts the composer's keyboard away (iOS, the platform's own gesture);
    // the chat's own hide-keyboard button stays for the case where the list is too short to drag.
    Box(modifier = modifier.fillMaxSize().dismissKeyboardOnDrag()) {
        LazyColumn(
            // Retire the arrival frame after measure, when its rows have read their flags; a row
            // that only scrolls into view later must never see one.
            modifier = Modifier.fillMaxSize().onPlaced { arrivals.retire() },
            state = listState,
            reverseLayout = true,
            contentPadding = contentPadding,
        ) {
            if (isPeerTyping) {
                item(key = KEY_TYPING, contentType = CONTENT_TYPE_TYPING) {
                    val isArrival = remember { arrivals.isArriving(KEY_TYPING) }
                    TypingIndicator(
                        modifier = rowAnimation(
                            motion = rowMotion,
                            reduceMotion = reduceMotion,
                            layoutDirection = layoutDirection,
                            isArrival = isArrival,
                        ),
                    )
                }
            }
            // One LazyColumn interval instead of one item() descriptor per row (F01). The unread
            // divider is folded into the same interval at its index, so a content change rebuilds
            // a handful of item descriptors rather than one per loaded message. Declaration order,
            // keys, contentTypes and the LazyItemScope row animations stay exactly the same, and
            // no wrapper objects are allocated for the rows.
            val dividerIndex = if (unreadIndex >= 0 && unreadIndex < items.size) unreadIndex else -1
            val rowCount = items.size + if (dividerIndex >= 0) 1 else 0
            fun isDivider(index: Int) = dividerIndex >= 0 && index == dividerIndex
            fun itemIndex(index: Int) = if (dividerIndex >= 0 && index > dividerIndex) index - 1 else index
            items(
                count = rowCount,
                key = { index ->
                    if (isDivider(index)) KEY_NEW_MESSAGES else items[itemIndex(index)].key
                },
                contentType = { index ->
                    if (isDivider(index)) CONTENT_TYPE_NEW_MESSAGES else items[itemIndex(index)].contentType()
                },
            ) { index ->
                if (isDivider(index)) {
                    // The line the reader looks for when they come back up: it sits where the rows
                    // they had already seen end, so it moves with the anchor rather than with scroll.
                    NewMessagesDivider(
                        visible = showUnreadDivider,
                        modifier = rowAnimation(
                            motion = rowMotion,
                            reduceMotion = reduceMotion,
                            layoutDirection = layoutDirection,
                        ),
                    )
                } else {
                    val row = items[itemIndex(index)]
                    val isArrival = remember(row.key) { arrivals.isArriving(row.key) }
                    when (row) {
                        is MessageItemUi -> MessageBubble(
                            message = row,
                            peerName = peerName,
                            isHighlighted = row.key == highlightedKey,
                            isJumpedTo = row.key == jumpedKey,
                            isSelected = row.key in selectedMessageKeys,
                            isSelectionMode = selectedMessageKeys.isNotEmpty(),
                            // Only the bubble the menu belongs to anchors it.
                            actions = actions?.takeIf { it.key == row.key },
                            isOffline = isOffline,
                            callbacks = callbacks,
                            playback = playback,
                            downloads = downloads,
                            listState = listState,
                            modifier = rowAnimation(
                                motion = rowMotion,
                                reduceMotion = reduceMotion,
                                layoutDirection = layoutDirection,
                                isArrival = isArrival,
                                arrivalSide = if (row.isMine) ArrivalSide.End else ArrivalSide.Start,
                                fadeOutOnRemoval = shouldFadeOutMessageRow(
                                    canPop = row.body.canPop(),
                                    deletionPending = row.key in deletionKeys,
                                    isSending = row.status == MessageStatusUi.Sending,
                                ),
                            ),
                            // The bubble reports its own bounds in root coordinates, so an explicit
                            // deletion starts exactly where it was even while the list is scrolled.
                            // A tombstone retains the last bubble bounds for its one real deletion
                            // transition; stickers have no bubble to pop.
                            onBubbleBounds = { bounds ->
                                // Only a first-seen or moved bubble needs a fresh BurstRow. Row
                                // facts change through bursts.update(), not through a placement, so
                                // an unchanged rectangle only refreshes the geometry LRU order.
                                if (row.body.canPop()) {
                                    if (bursts.needsBoundsRefresh(row.key, bounds)) {
                                        bursts.track(
                                            key = row.key,
                                            rect = bounds,
                                            row = BurstRow(
                                                key = row.key,
                                                poppable = true,
                                                isMine = row.isMine,
                                                sending = row.status == MessageStatusUi.Sending,
                                            ),
                                        )
                                    } else {
                                        bursts.touch(row.key)
                                    }
                                }
                            },
                            shouldTrackBubbleBounds = shouldTrackBubbleBounds,
                        )
                        is GroupEventItemUi -> GroupEventRow(
                            event = row,
                            modifier = rowAnimation(
                                motion = rowMotion,
                                reduceMotion = reduceMotion,
                                layoutDirection = layoutDirection,
                                isArrival = isArrival,
                            ),
                        )
                        is DaySeparatorUi -> DaySeparator(
                            separator = row,
                            modifier = rowAnimation(
                                motion = rowMotion,
                                reduceMotion = reduceMotion,
                                layoutDirection = layoutDirection,
                                isArrival = isArrival,
                            ),
                        )
                    }
                }
            }
            if (loadOlderStatus != LoadMoreStatus.Idle) {
                item(key = KEY_LOADING_OLDER, contentType = CONTENT_TYPE_LOADING) {
                    LoadMoreFooter(status = loadOlderStatus, onRetry = onRetryLoadOlder)
                }
            }
        }
        // Popping bubbles float over the rows, in root coordinates; the layer is a plain drawing
        // canvas that never touches them back and never takes a pointer event.
        MessageBurstLayer(bursts, Modifier.matchParentSize())
        // A cancelled send's bubble on its way back to the composer's send button: the same kind
        // of layer, drawn under the composer so the bubble slips beneath it (P7).
        MessageRecallLayer(bursts, Modifier.matchParentSize())
        // Reactions on their way from the picker to their bubble: drawn over the rows, just as
        // pointer-transparent, in window coordinates because the picker is its own window on
        // Android (R-MOT-9).
        LocalReactionFlights.current?.let { flights ->
            ReactionFlightLayer(flights, Modifier.matchParentSize())
        }
    }
}

/** How strongly the rule of the new-message line takes the accent colour. */
private const val NEW_MESSAGES_RULE_ALPHA = 0.4f

/**
 * The line between what the reader has seen and what arrived while they were reading further up —
 * the rows the jump-to-latest button counts, marked where they start.
 *
 * A row that is inserted is composed already visible, which would push the list by the height of a
 * line; this one is inserted collapsed and opened on the next frame, so the line folds out of the
 * gap it is about to fill. When the reader reaches the bottom the anchor catches up and the row
 * leaves, its neighbours sliding through `animateItem`. Under reduce motion both are fades and
 * nothing folds (R-MOT-8).
 */
@Composable
private fun NewMessagesDivider(visible: Boolean, modifier: Modifier = Modifier) {
    val motion = MaterialTheme.motionScheme
    val reduceMotion = rememberMetoReduceMotion()
    var opened by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { opened = true }
    val enter = if (reduceMotion) {
        fadeIn(motion.fastEffectsSpec())
    } else {
        expandVertically(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec())
    }
    val exit = if (reduceMotion) {
        fadeOut(motion.fastEffectsSpec())
    } else {
        shrinkVertically(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec())
    }
    AnimatedVisibility(visible = visible && opened, enter = enter, exit = exit, modifier = modifier) {
        NewMessagesRule()
    }
}

@Composable
private fun NewMessagesRule() {
    val accent = MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Rule(accent)
        Text(
            text = stringResource(Res.string.chat_new_messages),
            style = MaterialTheme.typography.labelMedium,
            color = accent,
            modifier = Modifier.padding(horizontal = MetoSpacing.md),
        )
        Rule(accent)
    }
}

@Composable
private fun RowScope.Rule(accent: Color) {
    Box(
        modifier = Modifier
            .weight(1f)
            .height(1.dp)
            .background(accent.copy(alpha = NEW_MESSAGES_RULE_ALPHA)),
    )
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

/**
 * Message-shaped loading rows in the same newest-first layout as the real conversation. Sharing
 * its padding keeps the newest placeholder above the composer and the oldest below the top bar.
 */
@Composable
internal fun MessageListPlaceholder(
    modifier: Modifier = Modifier,
    topInset: () -> Dp = { 0.dp },
    bottomInset: () -> Dp = { 0.dp },
) {
    val contentPadding = remember(topInset, bottomInset) { MessageListPadding(topInset, bottomInset) }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        reverseLayout = true,
        contentPadding = contentPadding,
        userScrollEnabled = false,
    ) {
        items(items = PlaceholderMessages) { message ->
            MessageBubblePlaceholder(message)
        }
    }
}

@Composable
private fun MessageBubblePlaceholder(message: MessagePlaceholder) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = if (message.isFirstInGroup) MetoSpacing.sm else MetoSpacing.xxs),
        horizontalArrangement = if (message.isMine) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(message.widthFraction),
            shape = PlaceholderBubbleShape,
            color = if (message.isMine) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
        ) {
            Column(
                modifier = Modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
            ) {
                message.lineWidths.forEach { lineWidth ->
                    MetoShimmer(
                        modifier = Modifier.fillMaxWidth(lineWidth).height(PlaceholderTextHeight),
                        shape = PlaceholderLineShape,
                    )
                }
                // The time and delivery state sit at the bottom end of a real text bubble too.
                MetoShimmer(
                    modifier = Modifier
                        .align(Alignment.End)
                        .width(PlaceholderMetaWidth)
                        .height(PlaceholderMetaHeight),
                    shape = PlaceholderLineShape,
                )
            }
        }
    }
}

/** The visual shape of one text bubble, without inventing message content. */
private data class MessagePlaceholder(
    val isMine: Boolean,
    val widthFraction: Float,
    val lineWidths: List<Float>,
    val isFirstInGroup: Boolean = true,
)

/** Newest first, matching index 0 at the bottom of the reversed message list. */
private val PlaceholderMessages = listOf(
    MessagePlaceholder(isMine = true, widthFraction = 0.38f, lineWidths = listOf(0.82f)),
    MessagePlaceholder(isMine = false, widthFraction = 0.62f, lineWidths = listOf(0.96f, 0.58f)),
    MessagePlaceholder(isMine = true, widthFraction = 0.52f, lineWidths = listOf(0.90f)),
    MessagePlaceholder(
        isMine = true,
        widthFraction = 0.70f,
        lineWidths = listOf(0.96f, 0.82f, 0.46f),
        isFirstInGroup = false,
    ),
    MessagePlaceholder(isMine = false, widthFraction = 0.44f, lineWidths = listOf(0.76f)),
    MessagePlaceholder(
        isMine = false,
        widthFraction = 0.64f,
        lineWidths = listOf(0.94f, 0.63f),
        isFirstInGroup = false,
    ),
    MessagePlaceholder(isMine = true, widthFraction = 0.56f, lineWidths = listOf(0.88f, 0.52f)),
    MessagePlaceholder(isMine = false, widthFraction = 0.48f, lineWidths = listOf(0.86f)),
)

private val PlaceholderBubbleShape = RoundedCornerShape(MetoSpacing.xl)
private val PlaceholderLineShape = RoundedCornerShape(MetoSpacing.xs)
private val PlaceholderTextHeight = 18.dp
private val PlaceholderMetaWidth = 36.dp
private val PlaceholderMetaHeight = 10.dp
