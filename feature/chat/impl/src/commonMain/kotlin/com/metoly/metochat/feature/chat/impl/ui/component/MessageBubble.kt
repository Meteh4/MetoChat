@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntRect
import com.metoly.metochat.core.designsystem.component.MetoDropdownMenu
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.designsystem.theme.rememberMetoReduceMotion
import com.metoly.metochat.core.domain.message.MessageLinks
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_link_open_domain
import com.metoly.metochat.feature.chat.impl.resources.chat_message_delete
import com.metoly.metochat.feature.chat.impl.resources.chat_message_deleted_mine
import com.metoly.metochat.feature.chat.impl.resources.chat_message_deleted_peer
import com.metoly.metochat.feature.chat.impl.resources.chat_message_deselect_label
import com.metoly.metochat.feature.chat.impl.resources.chat_message_encrypted
import com.metoly.metochat.feature.chat.impl.resources.chat_message_failed
import com.metoly.metochat.feature.chat.impl.resources.chat_message_mentions_you
import com.metoly.metochat.feature.chat.impl.resources.chat_message_retry
import com.metoly.metochat.feature.chat.impl.resources.chat_message_select_label
import com.metoly.metochat.feature.chat.impl.resources.chat_message_unsupported
import com.metoly.metochat.feature.chat.impl.resources.chat_reply_swipe_hint
import com.metoly.metochat.feature.chat.impl.ui.ChatAction
import com.metoly.metochat.feature.chat.impl.ui.audio.AudioPlayback
import com.metoly.metochat.feature.chat.impl.ui.component.actions.MessageActionsMenu
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.AudioFileMessage
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.DocumentRow
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.ImageAlbum
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.LinkPreviewCard
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.LocationPreview
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.MediaBubbleWidth
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.mediaContentOutline
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.PollBody
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.StickerBody
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.MessageMeta
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.ReactionChips
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.ReplyQuote
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.SeenByLine
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.SECONDARY_CONTENT_ALPHA
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.UploadOverlay
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.VideoPreview
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.VoiceMessage
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloads
import com.metoly.metochat.feature.chat.impl.ui.model.LinkPreviewUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageActionsUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageStatusUi
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private const val MAX_WIDTH_FRACTION = 0.8f

/** How strongly a mentioned name stands out of the text. */
private const val MENTION_ALPHA = 0.14f

/**
 * The reader's own mention: 18 % instead of the 28 % that failed AA once the words keep the
 * bubble's own colour — the worst combination (own bubble, dark theme) measures 4.77:1.
 */
private const val MENTION_VIEWER_ALPHA = 0.18f
private const val SENDING_ALPHA = 0.7f
private const val HIGHLIGHT_ALPHA = 0.18f

/** How long a jumped-to message pulses its tint before the chat lets it go (P8). */
private const val JUMP_PULSE_MILLIS = 640

/** A reduced-motion jump keeps one soft pulse; standard motion uses the full two-beat highlight. */
internal fun jumpPulseDurationMillis(reduceMotion: Boolean): Int =
    if (reduceMotion) JUMP_PULSE_MILLIS / 2 else JUMP_PULSE_MILLIS

/** A long-pressed bubble dips to this scale and springs back. */
private const val PRESSED_SCALE = 0.96f
private const val REACTIONS_ENTER_SCALE = 0.5f
private const val QUOTE_ALPHA = 0.12f
private val ReactionOverlap = MetoSpacing.xs + MetoSpacing.xxs
private val DeletedIconSize = MetoSpacing.lg

/** The lock of a sealed row, sized like the tombstone's icon beside it. */
private val SealedIconSize = MetoSpacing.lg
/**
 * The bubble's corner radius. The delete burst reads it too, so the pieces it cuts tile the bubble
 * the row drew instead of an approximation of it (R-MOT-7).
 */
internal val BubbleCornerRadius = MetoSpacing.xl
private val BubbleShape = RoundedCornerShape(BubbleCornerRadius)

/** Space between the bubble edge and media and attachment cards. */
private val MediaInset = MetoSpacing.xxs

/**
 * Whether a placement needs the root-coordinate walk (F08).
 *
 * `MessageList` only uses the reported bounds for a bubble the deletion layer can pop; a sticker
 * and a tombstone have none, yet their placements still paid for `boundsInRoot()` and an `IntRect`
 * on every frame. The scroll gate from task 1 stays exactly as it was: while the list is moving
 * and no deletion is pending, even a poppable bubble skips the walk. `deletionPending` stays a
 * provider so the pending-deletion read is still short-circuited when it is not needed.
 */
internal fun shouldMeasureBubbleBounds(
    canPop: Boolean,
    isScrolling: Boolean,
    deletionPending: () -> Boolean,
): Boolean = canPop && (!isScrolling || deletionPending())

/**
 * A chat bubble: own messages on the end side in the primary container, the peer's on the start side.
 * The body depends on the message kind; time and delivery state sit at the bottom, a quoted
 * message on top and reactions underneath.
 *
 * - Long press (anywhere, also on photos) starts or extends multi-selection; swiping towards the
 *   end replies (stored messages only) when selection mode is inactive.
 * - Outside selection mode, a failed own message opens Retry / Delete when tapped, and a sending
 *   one with files can be canceled.
 *
 * Motion: an edit or a deletion crossfades the body and resizes the bubble with it, reactions and
 * the failure note expand in, and a long press briefly presses the bubble in. Nothing animates
 * when a row merely scrolls into view.
 *
 * @param peerName fallback label shown when a quoted sender name is unavailable.
 * @param isHighlighted tinted while its actions are open.
 * @param isJumpedTo briefly after the chat scrolled to it from a quote or a search result: the tint
 *   pulses instead of resting, because the eye has just been moved and needs a target (P8).
 * @param isSelected whether this message is in the current multi-selection.
 * @param isSelectionMode whether taps select messages instead of activating their content.
 * @param onBubbleBounds where the bubble itself was laid out, in root coordinates — the burst that
 *   pops a deleted bubble starts from the bubble, not from the full-width row it sits in.
 * @param shouldTrackBubbleBounds whether the burst layer needs those bounds right now. A scroll
 *   re-places every visible bubble on every frame; unless a deletion is pending, that frame does
 *   not need a root-coordinate walk or a bounds write. A sticker or a tombstone never needs one
 *   (R-PERF-5/R-PERF-8, F08).
 */
@Composable
internal fun MessageBubble(
    message: MessageItemUi,
    peerName: String,
    isHighlighted: Boolean,
    isJumpedTo: Boolean,
    isSelected: Boolean,
    isSelectionMode: Boolean,
    callbacks: MessageCallbacks,
    playback: AudioPlayback,
    downloads: MediaDownloads,
    listState: LazyListState,
    modifier: Modifier = Modifier,
    actions: MessageActionsUi? = null,
    isOffline: Boolean = false,
    onBubbleBounds: (IntRect) -> Unit = {},
    shouldTrackBubbleBounds: () -> Boolean = { false },
) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val isFailed = message.status == MessageStatusUi.Failed
    val isSending = message.status == MessageStatusUi.Sending
    val isActive = message.body != MessageBodyUi.Deleted &&
        message.body != MessageBodyUi.Unsupported &&
        message.body != MessageBodyUi.Encrypted &&
        message.body !is MessageBodyUi.System
    // A sticker has no bubble: it is drawn on the chat background, so its text uses the surface colors.
    val isSticker = message.body is MessageBodyUi.Sticker
    val container = when {
        isSticker -> Color.Transparent
        message.isMine -> colors.primaryContainer
        else -> colors.surfaceContainerHigh
    }
    val content = if (message.isMine && !isSticker) colors.onPrimaryContainer else colors.onSurface
    var isMenuOpen by remember { mutableStateOf(false) }
    val haptics = rememberMetoHaptics()
    val scope = rememberCoroutineScope()
    val pressScale = remember { Animatable(1f) }
    val pressSpec by rememberUpdatedState(motion.fastSpatialSpec<Float>())
    // Long press starts a selection and opens the message's own menu on the bubble: dismissing the
    // menu leaves the selection in place, so selecting several messages keeps working (ADR 0005).
    val onLongPress = remember(message.key, isSelected, callbacks, haptics, scope) {
        {
            haptics.longPress()
            if (!isSelected) callbacks.onToggleSelection(message.key)
            callbacks.onChatAction(ChatAction.OpenMessageActions(message.key))
            scope.launch {
                pressScale.animateTo(PRESSED_SCALE, pressSpec)
                pressScale.animateTo(1f, pressSpec)
            }
            Unit
        }
    }
    val onReply = remember(message.key, callbacks) { { callbacks.onReply(message.key) } }
    val onSeenBy = remember(message.key, callbacks) { { callbacks.onOpenSeenBy(message.key) } }
    val longPressLabel = stringResource(
        if (isSelected) Res.string.chat_message_deselect_label else Res.string.chat_message_select_label,
    )
    val replyActionLabel = stringResource(Res.string.chat_reply_swipe_hint)
    val textBody = message.body as? MessageBodyUi.Text
    val linkAccessibilityActions = rememberLinkAccessibilityActions(
        textBody = textBody,
        onOpenLink = callbacks.onOpenLink,
    )
    // A screen-reader action list is pure allocation when the bubble has not changed. Keeping it
    // behind `remember` also keeps the very same CustomAccessibilityAction instances, so the
    // semantics tree of a scrolling list is not rebuilt from fresh lambdas on every pass (F08).
    val canReply = message.messageId != null && isActive && !isSelectionMode
    val includeLinks = isActive && !isFailed && !isSelectionMode
    val bubbleCustomActions = remember(
        canReply,
        replyActionLabel,
        onReply,
        linkAccessibilityActions,
        includeLinks,
    ) {
        chatBubbleCustomActions(
            canReply = canReply,
            replyActionLabel = replyActionLabel,
            onReply = onReply,
            linkActions = linkAccessibilityActions,
            includeLinks = includeLinks,
        )
    }
    // The highlight is colour and weight, which a screen reader cannot see; when the message calls
    // the reader by name, say so once, as a state of the bubble (F-19).
    val mentionsViewer = textBody?.mentions?.any { it.isViewer } == true
    val mentionDescription = stringResource(Res.string.chat_message_mentions_you)
    // Read in the draw phase; the row is not recomposed while a tint moves.
    val restingHighlight = animateColorAsState(
        targetValue = if (isHighlighted) colors.primary.copy(alpha = HIGHLIGHT_ALPHA) else Color.Transparent,
        animationSpec = motion.defaultEffectsSpec(),
        label = "highlight",
    )
    // A jump moves the whole screen first: a tint that faded in at the same moment would be lost in
    // the scroll, so it pulses twice and rests on the second beat (P8). Under reduce motion it
    // pulses once — the information stays, the repetition does not.
    // Only the row currently jumped to owns a pulse animation/effect; ordinary visible messages
    // do not need a dormant Animatable or LaunchedEffect (F08).
    val pulse = remember(isJumpedTo) { if (isJumpedTo) Animatable(0f) else null }
    if (pulse != null) {
        val reduceMotion = rememberMetoReduceMotion()
        LaunchedEffect(pulse) {
            pulse.snapTo(0f)
            pulse.animateTo(
                targetValue = 0f,
                animationSpec = keyframes {
                    durationMillis = jumpPulseDurationMillis(reduceMotion)
                    if (reduceMotion) {
                        1f at JUMP_PULSE_MILLIS / 6
                        0f at JUMP_PULSE_MILLIS / 3
                    } else {
                        1f at JUMP_PULSE_MILLIS / 6
                        0f at JUMP_PULSE_MILLIS / 3
                        1f at JUMP_PULSE_MILLIS / 2
                        0f at JUMP_PULSE_MILLIS * 4 / 5
                    }
                },
            )
        }
    }

    Row(
        // The tint is read while drawing: the highlight animation does not recompose the row.
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                if (isJumpedTo) {
                    drawRect(colors.primary.copy(alpha = HIGHLIGHT_ALPHA * (pulse?.value ?: 0f)))
                } else {
                    drawRect(restingHighlight.value)
                }
            }
            .padding(top = if (message.isFirstInGroup) MetoSpacing.sm else MetoSpacing.xxs),
        horizontalArrangement = if (message.isMine) Arrangement.End else Arrangement.Start,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = if (message.isMine) Alignment.End else Alignment.Start,
        ) {
            if (!message.isMine && message.isFirstInGroup && message.senderName != null) {
                Text(
                    text = message.senderName,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(MAX_WIDTH_FRACTION).padding(start = MediaInset, bottom = MetoSpacing.xxs),
                )
            }
            SwipeToReply(
                enabled = message.messageId != null && isActive && !isSelectionMode,
                onReply = onReply,
                modifier = Modifier.fillMaxWidth(),
                bubbleAlignment = if (message.isMine) Alignment.CenterEnd else Alignment.CenterStart,
                maxBubbleWidthFraction = MAX_WIDTH_FRACTION,
            ) {
                Surface(
                    onClick = {
                        if (isActive) {
                            if (isSelectionMode) {
                                haptics.toggled(isOn = !isSelected)
                                callbacks.onToggleSelection(message.key)
                            } else {
                                isMenuOpen = true
                            }
                        }
                    },
                    enabled = isActive && (isSelectionMode || isFailed),
                    shape = BubbleShape,
                    border = if (isSelected) BorderStroke(MetoSpacing.xxs, colors.primary) else null,
                    color = if (isSending && message.body is MessageBodyUi.Text) container.copy(alpha = SENDING_ALPHA) else container,
                    contentColor = content,
                    modifier = Modifier
                        .graphicsLayer {
                            scaleX = pressScale.value
                            scaleY = pressScale.value
                        }
                        // The bubble's own bounds, not the row's: the row is full width and carries
                        // the sender name and the delivery note, so a burst from those bounds would
                        // paint a rectangle around the message instead of the message.
                        .onGloballyPositioned { coordinates ->
                            // This callback runs for every placed bubble on every frame of a
                            // scroll. Reading listState here is a layout-phase read, not a
                            // composition read: it cannot schedule a recomposition. Bounds are
                            // still reported while a deletion burst is pending, and once the
                            // scroll settles the next placement refreshes them. Rows with no
                            // bubble to pop skip the walk: MessageList's callback ignored them.
                            if (!shouldMeasureBubbleBounds(
                                    canPop = message.body.canPop(),
                                    isScrolling = listState.isScrollInProgress,
                                    deletionPending = shouldTrackBubbleBounds,
                                )
                            ) {
                                return@onGloballyPositioned
                            }
                            val bounds = coordinates.boundsInRoot()
                            onBubbleBounds(
                                IntRect(
                                    left = bounds.left.roundToInt(),
                                    top = bounds.top.roundToInt(),
                                    right = bounds.right.roundToInt(),
                                    bottom = bounds.bottom.roundToInt(),
                                ),
                            )
                        }
                        .longPressAnywhere(enabled = isActive, onLongPress = onLongPress)
                        .semantics {
                            if (isActive) {
                                selected = isSelected
                                onLongClick(label = longPressLabel) {
                                    onLongPress()
                                    true
                                }
                            }
                            if (mentionsViewer) stateDescription = mentionDescription
                            customActions = bubbleCustomActions
                        },
                ) {
                    val reply = message.reply
                    // The menu is a window of its own, anchored to this bubble: it is placed here,
                    // not at the row, so a short message still gets a menu hinged to itself.
                    Box(propagateMinConstraints = true) {
                        QuotedBubbleLayout(
                            quote = if (reply == null) {
                                null
                            } else {
                                {
                                    ReplyQuote(
                                        reply = reply,
                                        peerName = peerName,
                                        accent = if (message.isMine) content else colors.primary,
                                        container = if (message.isMine) content.copy(alpha = QUOTE_ALPHA) else colors.primary.copy(alpha = QUOTE_ALPHA),
                                        modifier = Modifier.padding(start = MediaInset, end = MediaInset, top = MediaInset),
                                        onClick = if (isSelectionMode) null else ({ callbacks.onOpenQuote(reply.messageId) }),
                                    )
                                }
                            },
                            bodyHasFixedWidth = message.body.hasFixedWidth(),
                        ) {
                            BubbleBody(
                                message = message,
                                callbacks = callbacks,
                                playback = playback,
                                downloads = downloads,
                                listState = listState,
                                // A failed message only opens its menu.
                                interactive = !isFailed && !isSelectionMode,
                                contentColor = content,
                            )
                        }
                        if (actions != null) {
                            MessageActionsMenu(
                                actions = actions,
                                onAction = callbacks.onChatAction,
                                onCopied = callbacks.onCopied,
                                onOpenInViewer = callbacks.onOpenInViewer,
                                onOpenReactionPicker = callbacks.onOpenReactionPicker,
                                isOffline = isOffline,
                            )
                        }
                    }
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth(MAX_WIDTH_FRACTION),
                horizontalAlignment = if (message.isMine) Alignment.End else Alignment.Start,
            ) {
                val reactionsVisibility = remember(message.key) {
                    MutableTransitionState(message.reactions.isNotEmpty())
                }
                reactionsVisibility.targetState = message.reactions.isNotEmpty()
                // Keep the animation subtree out of the common no-reactions row; retain it while
                // either the enter target or the exit's current state is visible (F08).
                if (reactionsVisibility.currentState || reactionsVisibility.targetState) {
                    AnimatedVisibility(
                        visibleState = reactionsVisibility,
                        enter = expandVertically(motion.fastSpatialSpec(), expandFrom = Alignment.Top) +
                            scaleIn(
                                motion.fastSpatialSpec(),
                                initialScale = REACTIONS_ENTER_SCALE,
                                transformOrigin = TransformOrigin(if (message.isMine) 1f else 0f, 0f),
                            ) +
                            fadeIn(motion.fastEffectsSpec()),
                        exit = shrinkVertically(motion.fastSpatialSpec(), shrinkTowards = Alignment.Top) +
                            fadeOut(motion.fastEffectsSpec()),
                        // Overlaps the bubble edge a little, like a sticker.
                        modifier = Modifier.offset(y = -ReactionOverlap),
                    ) {
                        ReactionChips(
                            reactions = message.reactions,
                            enabled = message.messageId != null && !isSelectionMode,
                            onToggle = { emoji -> message.messageId?.let { callbacks.onToggleReaction(it, emoji) } },
                            modifier = Modifier.padding(horizontal = MetoSpacing.sm),
                        )
                    }
                }
                // Under the last message of a run a group has read: who has seen it (ADR 0046).
                val seenBy = message.groupReceipt?.takeIf { message.isLastInGroup && !isSelectionMode && it.seen.isNotEmpty() }
                val seenByVisibility = remember(message.key) { MutableTransitionState(seenBy != null) }
                seenByVisibility.targetState = seenBy != null
                if (seenByVisibility.currentState || seenByVisibility.targetState) {
                    AnimatedVisibility(
                        visibleState = seenByVisibility,
                        enter = expandVertically(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
                        exit = shrinkVertically(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
                    ) {
                        seenBy?.let { receipt ->
                            // Aligned to the end by the bubble column, like the failure note.
                            SeenByLine(receipt = receipt, onClick = onSeenBy)
                        }
                    }
                }
                val failedVisibility = remember(message.key) { MutableTransitionState(isFailed) }
                failedVisibility.targetState = isFailed
                if (failedVisibility.currentState || failedVisibility.targetState) {
                    AnimatedVisibility(
                        visibleState = failedVisibility,
                        enter = expandVertically(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
                        exit = shrinkVertically(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
                    ) {
                        Text(
                            text = stringResource(Res.string.chat_message_failed),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.error,
                            modifier = Modifier.padding(top = MetoSpacing.xxs, end = MetoSpacing.xs),
                        )
                    }
                }
                MetoDropdownMenu(expanded = isMenuOpen, onDismissRequest = { isMenuOpen = false }) {
                    item(Res.string.chat_message_retry) { callbacks.onRetry(message.clientId) }
                    item(Res.string.chat_message_delete, isDestructive = true) { callbacks.onDelete(message.clientId) }
                }
            }
        }
    }
}

/** Photos, videos, voice notes, files and maps have a set width; the quote above them follows it. */
private fun MessageBodyUi.hasFixedWidth(): Boolean = when (this) {
    is MessageBodyUi.Images, is MessageBodyUi.Video, is MessageBodyUi.Audio, is MessageBodyUi.AudioFile,
    is MessageBodyUi.Document, is MessageBodyUi.Location, is MessageBodyUi.Sticker, is MessageBodyUi.Poll,
    -> true
    is MessageBodyUi.Text, is MessageBodyUi.System,
    MessageBodyUi.Unsupported, MessageBodyUi.Deleted, MessageBodyUi.Encrypted -> false
}

/**
 * The quote above the body, both as wide as the wider of the two: a short reply to a long
 * message widens to the quote, and a long reply widens the quote. Bodies with a set width
 * ([bodyHasFixedWidth]) keep it, and the quote is cut to fit. Intrinsic width is asked of the
 * quote only (texts and fixed-size images), never of the body.
 */
@Composable
private fun QuotedBubbleLayout(
    quote: (@Composable () -> Unit)?,
    bodyHasFixedWidth: Boolean,
    body: @Composable () -> Unit,
) {
    if (quote == null) {
        body()
        return
    }
    Layout(contents = listOf(quote, body)) { (quoteMeasurables, bodyMeasurables), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val quoteWidth = if (bodyHasFixedWidth) {
            0
        } else {
            quoteMeasurables.maxOfOrNull { it.maxIntrinsicWidth(Constraints.Infinity) }?.coerceAtMost(loose.maxWidth) ?: 0
        }
        val bodies = bodyMeasurables.map { it.measure(loose.copy(minWidth = quoteWidth)) }
        val width = bodies.maxOfOrNull { it.width } ?: quoteWidth
        val quotes = quoteMeasurables.map { it.measure(Constraints.fixedWidth(width)) }
        val quoteHeight = quotes.sumOf { it.height }
        layout(width, quoteHeight + bodies.sumOf { it.height }) {
            var y = 0
            quotes.forEach { placeable ->
                placeable.place(0, y)
                y += placeable.height
            }
            bodies.forEach { placeable ->
                placeable.place(0, y)
                y += placeable.height
            }
        }
    }
}

/**
 * The text with every mention it carries highlighted (ADR 0040): a tint marks the called name
 * without a badge or a second line, and the reader's own mention adds weight and an underline, so
 * "who was this for" is answered by the eye before the words are read.
 *
 * The words keep the bubble's own text colour. Painting them in the accent over a tint of that same
 * accent is what drove the span below the 4.5:1 AA floor in three of the four theme/bubble
 * combinations (F-18): the tint alone measures 5.21–11.64:1 for the bubble's own colour, and weight
 * plus underline is a second signal that survives colour blindness.
 */
@Composable
private fun MessageBodyUi.Text.highlightedText(
    isMine: Boolean,
    contentColor: Color,
    interactive: Boolean,
    onOpenLink: (String) -> Unit,
): AnnotatedString {
    if (mentions.isEmpty() && links.isEmpty()) return AnnotatedString(text)
    // Contrast-verified across all four theme × side combinations (ADR 0040 & ADR 0045):
    // own bubbles use `onPrimaryContainer` (7.21:1 on `primaryContainer`), peer bubbles use
    // `primary` (5.27:1 Light / 8.46:1 Dark on `surfaceContainerHigh`), plus underline (R-COMP-29).
    val accent = if (isMine) contentColor else MaterialTheme.colorScheme.primary
    val background = accent.copy(alpha = MENTION_ALPHA)
    val viewerBackground = accent.copy(alpha = MENTION_VIEWER_ALPHA)
    val currentOnOpenLink by rememberUpdatedState(onOpenLink)
    return remember(this, accent, background, viewerBackground, interactive) {
        buildAnnotatedString {
            append(text)
            mentions.forEach { mention ->
                addStyle(
                    SpanStyle(
                        background = if (mention.isViewer) viewerBackground else background,
                        fontWeight = FontWeight.SemiBold,
                        textDecoration = if (mention.isViewer) TextDecoration.Underline else null,
                    ),
                    start = mention.start.coerceIn(0, text.length),
                    end = mention.end.coerceIn(0, text.length),
                )
            }
            val linkStyle = SpanStyle(
                color = accent,
                textDecoration = TextDecoration.Underline,
            )
            links.forEach { span ->
                val start = span.start.coerceIn(0, text.length)
                val end = span.end.coerceIn(0, text.length)
                if (start < end) {
                    if (interactive) {
                        addLink(
                            url = LinkAnnotation.Url(
                                url = span.url,
                                styles = TextLinkStyles(style = linkStyle),
                                linkInteractionListener = { currentOnOpenLink(span.url) },
                            ),
                            start = start,
                            end = end,
                        )
                    } else {
                        addStyle(linkStyle, start = start, end = end)
                    }
                }
            }
        }
    }
}

@Composable
private fun BubbleBody(
    message: MessageItemUi,
    callbacks: MessageCallbacks,
    playback: AudioPlayback,
    downloads: MediaDownloads,
    listState: LazyListState,
    interactive: Boolean,
    contentColor: Color,
) {
    val isSending = message.status == MessageStatusUi.Sending
    val mediaShape = BubbleShape
    val onCancel = { callbacks.onDelete(message.clientId) }
    val uploadOverlay: (@Composable () -> Unit)? = if (isSending) {
        { UploadOverlay(progress = message.uploadProgress, onCancel = onCancel, canCancel = interactive) }
    } else {
        null
    }

    val motion = MaterialTheme.motionScheme
    val bodyTransitionState = remember(message.key) { MutableTransitionState(message.body) }
    bodyTransitionState.targetState = message.body
    val bodyTransition = rememberTransition(bodyTransitionState, label = "MessageBody")

    // Scoped to `message.key`: live edits/deletions crossfade & resize smoothly, whereas
    // `LazyColumn` slot recycling across different messages starts settled on Frame 0 (R-MOT-3).
    bodyTransition.AnimatedContent(
        transitionSpec = {
            (fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.defaultEffectsSpec()))
                .using(SizeTransform(clip = true) { _, _ -> motion.defaultSpatialSpec() })
        },
        contentKey = { body -> if (body is MessageBodyUi.Text) body.text else body },
    ) { body ->
        when (body) {
            is MessageBodyUi.Text -> {
                val lastLinkPreview = remember(message.key) { arrayOfNulls<LinkPreviewUi>(1) }
                if (body.linkPreview != null) lastLinkPreview[0] = body.linkPreview
                val previewVisibility = remember(message.key) {
                    MutableTransitionState(body.linkPreview != null)
                }
                previewVisibility.targetState = body.linkPreview != null
                Column(
                    modifier = Modifier.padding(
                        horizontal = MetoSpacing.md,
                        vertical = MetoSpacing.sm,
                    ),
                ) {
                    Text(
                        text = body.highlightedText(
                            isMine = message.isMine,
                            contentColor = contentColor,
                            interactive = interactive,
                            onOpenLink = callbacks.onOpenLink,
                        ),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    if (previewVisibility.currentState || previewVisibility.targetState) {
                        AnimatedVisibility(
                            visibleState = previewVisibility,
                            enter = expandVertically(motion.defaultSpatialSpec()) + fadeIn(motion.defaultEffectsSpec()),
                            exit = shrinkVertically(motion.defaultSpatialSpec()) + fadeOut(motion.defaultEffectsSpec()),
                        ) {
                            lastLinkPreview[0]?.let { preview ->
                                LinkPreviewCard(
                                    preview = preview,
                                    enabled = interactive,
                                    onOpen = callbacks.onOpenLink,
                                    modifier = Modifier.padding(top = MetoSpacing.sm, bottom = MetoSpacing.xxs),
                                )
                            }
                        }
                    }
                    MessageMeta(
                        message.time,
                        message.status,
                        message.isEdited,
                        contentColor,
                        Modifier.align(Alignment.End),
                        isStarred = message.isStarred,
                    )
                }
            }

            is MessageBodyUi.Images -> MediaColumn(message, body.caption, contentColor) {
                Box(contentAlignment = Alignment.Center) {
                    ImageAlbum(
                        images = body.images,
                        downloads = downloads,
                        // A photo of somebody else is fetched as soon as it is on screen; the user's own is on its way out.
                        autoDownload = !message.isMine,
                        enabled = interactive,
                        onOpen = { index -> callbacks.onOpenMedia(message.clientId, index) },
                        onDownload = { image, automatic -> callbacks.onDownloadMedia(image.source, image.file, automatic) },
                        listState = listState,
                        modifier = Modifier.mediaContentOutline(mediaShape).clip(mediaShape),
                        // The tiles carry the viewer's own page keys, so the photo the user taps is
                        // the element the viewer opens with (P5).
                        sharedKeyPrefix = message.clientId,
                    )
                    uploadOverlay?.invoke()
                }
            }

            is MessageBodyUi.Video -> MediaColumn(message, body.caption, contentColor) {
                VideoPreview(
                    video = body,
                    download = downloads.stateOf(body.source),
                    enabled = interactive && !isSending,
                    onOpen = { callbacks.onOpenMedia(message.clientId, 0) },
                    onDownload = { callbacks.onDownloadMedia(body.source, body.file, /* isAutomatic = */ false) },
                    isOwn = message.isMine,
                    modifier = Modifier.mediaContentOutline(mediaShape).clip(mediaShape),
                    overlay = uploadOverlay,
                )
            }

            is MessageBodyUi.Audio -> Column(modifier = Modifier.padding(MediaInset)) {
                VoiceMessage(
                    messageKey = message.key,
                    audio = body,
                    downloads = downloads,
                    playback = playback,
                    isSending = isSending,
                    uploadProgress = message.uploadProgress,
                    onDownload = { callbacks.onDownloadMedia(body.source, body.file, /* isAutomatic = */ false) },
                    onPrepare = { callbacks.onPrepareAudio(message.key, body.source) },
                    isOwn = message.isMine,
                    shape = mediaShape,
                    enabled = interactive,
                )
                MessageMeta(
                    message.time,
                    message.status,
                    message.isEdited,
                    contentColor,
                    Modifier.align(Alignment.End).padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xxs),
                    isStarred = message.isStarred,
                )
            }

            is MessageBodyUi.AudioFile -> Column(modifier = Modifier.padding(MediaInset)) {
                AudioFileMessage(
                    messageKey = message.key,
                    audio = body,
                    downloads = downloads,
                    playback = playback,
                    isSending = isSending,
                    uploadProgress = message.uploadProgress,
                    onDownload = { callbacks.onDownloadMedia(body.source, body.file, /* isAutomatic = */ false) },
                    onPrepare = { callbacks.onPrepareAudio(message.key, body.source) },
                    isOwn = message.isMine,
                    shape = mediaShape,
                    enabled = interactive,
                )
                Caption(body.caption)
                MessageMeta(
                    message.time,
                    message.status,
                    message.isEdited,
                    contentColor,
                    Modifier.align(Alignment.End).padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xxs),
                    isStarred = message.isStarred,
                )
            }

            is MessageBodyUi.Document -> {
                val openingDocumentKey by callbacks.openingDocumentKey.collectAsStateWithLifecycle()
                Column(modifier = Modifier.padding(MediaInset)) {
                    DocumentRow(
                        document = body,
                        isBusy = message.key == openingDocumentKey || (isSending && message.uploadProgress == null),
                        uploadProgress = message.uploadProgress,
                        enabled = interactive,
                        onOpen = { callbacks.onOpenDocument(message.key, body.source, body.fileName) },
                        shape = mediaShape,
                    )
                    Caption(body.caption)
                    MessageMeta(
                        message.time,
                        message.status,
                        message.isEdited,
                        contentColor,
                        Modifier.align(Alignment.End).padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xxs),
                        isStarred = message.isStarred,
                    )
                }
            }

            is MessageBodyUi.Sticker -> StickerBody(
                message = message,
                sticker = body.sticker,
                contentColor = contentColor,
                overlay = uploadOverlay,
                stickerAssets = callbacks.stickerAssets,
                isScreenVisible = callbacks.isScreenVisible(),
                listState = listState,
                onLoadStickerAsset = callbacks.onLoadStickerAsset,
                onUnloadStickerAsset = callbacks.onUnloadStickerAsset,
                enabled = interactive,
                onOpen = { callbacks.onOpenSticker(message.key, body.sticker) },
            )
            is MessageBodyUi.Poll -> PollBody(
                message = message,
                poll = body.poll,
                contentColor = contentColor,
                votingPollIds = callbacks.votingPollIds,
                interactive = interactive,
                onVote = { optionIds -> message.messageId?.let { callbacks.onVotePoll(it, optionIds) } },
            )
            is MessageBodyUi.System -> Unit

            is MessageBodyUi.Location -> MediaColumn(message, caption = null, contentColor) {
                LocationPreview(
                    location = body,
                    enabled = interactive,
                    onOpen = { callbacks.onOpenLocation(body.latitude, body.longitude, body.label) },
                    modifier = Modifier.mediaContentOutline(mediaShape).clip(mediaShape),
                )
            }

            MessageBodyUi.Deleted -> DeletedBody(message.isMine, message.time, contentColor)

            MessageBodyUi.Unsupported -> Column(modifier = Modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm)) {
                Text(
                    text = stringResource(Res.string.chat_message_unsupported),
                    style = MaterialTheme.typography.bodyMedium,
                    fontStyle = FontStyle.Italic,
                )
                MessageMeta(
                    message.time,
                    message.status,
                    message.isEdited,
                    contentColor,
                    Modifier.align(Alignment.End),
                    isStarred = message.isStarred,
                )
            }

            // Sealed and not opened on this device: a lock and the plain truth, never "this
            // message needs a newer version" (ADR 0048 §2.3).
            MessageBodyUi.Encrypted -> SealedBody(message, contentColor)
        }
    }
}

/** Media inset in the bubble, an optional caption, then time and state. */
@Composable
private fun MediaColumn(
    message: MessageItemUi,
    caption: String?,
    contentColor: Color,
    media: @Composable () -> Unit,
) {
    Column(modifier = Modifier.padding(MediaInset).width(MediaBubbleWidth)) {
        media()
        Caption(caption)
        MessageMeta(
            message.time,
            message.status,
            message.isEdited,
            contentColor,
            Modifier.align(Alignment.End).padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xxs),
            isStarred = message.isStarred,
        )
    }
}

@Composable
private fun Caption(caption: String?) {
    if (caption == null) return
    Text(
        text = caption,
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.padding(start = MetoSpacing.sm, end = MetoSpacing.sm, top = MetoSpacing.xs),
    )
}

/**
 * "Encrypted message": a sealed row this device has not opened (ADR 0048 §2.3) — either still
 * being opened or sealed for a key this device no longer holds.
 */
@Composable
private fun SealedBody(message: MessageItemUi, contentColor: Color) {
    Column(
        modifier = Modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(MetoIcons.Lock),
                contentDescription = null,
                tint = contentColor.copy(alpha = SECONDARY_CONTENT_ALPHA),
                modifier = Modifier.size(SealedIconSize),
            )
            Text(
                text = stringResource(Res.string.chat_message_encrypted),
                style = MaterialTheme.typography.bodyMedium,
                fontStyle = FontStyle.Italic,
                color = contentColor.copy(alpha = SECONDARY_CONTENT_ALPHA),
            )
        }
        MessageMeta(
            message.time,
            message.status,
            message.isEdited,
            contentColor,
            Modifier.align(Alignment.End),
            isStarred = message.isStarred,
        )
    }
}

/** "This message was deleted", the tombstone an edited-in `AnimatedContent` crossfades into. */
@Composable
private fun DeletedBody(isMine: Boolean, time: String, contentColor: Color) {
    Column(
        modifier = Modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = painterResource(MetoIcons.Block),
                contentDescription = null,
                tint = contentColor.copy(alpha = SECONDARY_CONTENT_ALPHA),
                modifier = Modifier.size(DeletedIconSize),
            )
            Text(
                text = stringResource(if (isMine) Res.string.chat_message_deleted_mine else Res.string.chat_message_deleted_peer),
                style = MaterialTheme.typography.bodyMedium,
                fontStyle = FontStyle.Italic,
                color = contentColor.copy(alpha = SECONDARY_CONTENT_ALPHA),
            )
        }
        MessageMeta(time, null, false, contentColor, Modifier.align(Alignment.End))
    }
}

@Immutable
@Serializable
internal data class AccessibleLinkTarget(
    val url: String,
    val labelTarget: String,
)

/**
 * Builds the bubble's screen-reader actions: reply first, then every openable link in reading
 * order. Pure on purpose so [MessageBubble] can cache the result across recompositions (F08).
 */
internal fun chatBubbleCustomActions(
    canReply: Boolean,
    replyActionLabel: String,
    onReply: () -> Unit,
    linkActions: List<CustomAccessibilityAction>,
    includeLinks: Boolean,
): List<CustomAccessibilityAction> = buildList {
    if (canReply) {
        add(CustomAccessibilityAction(replyActionLabel) { onReply(); true })
    }
    if (includeLinks) addAll(linkActions)
}

@Composable
private fun rememberLinkAccessibilityActions(
    textBody: MessageBodyUi.Text?,
    onOpenLink: (String) -> Unit,
): List<CustomAccessibilityAction> {
    val currentOnOpenLink by rememberUpdatedState(onOpenLink)
    val targets = remember(textBody) { textBody?.let(::resolveAccessibleLinkTargets) ?: emptyList() }
    // Labels are resolved in composition so a locale change is seen; the actions themselves are
    // cached by a String key, otherwise every recomposition would allocate a fresh list again.
    val labels = targets.map { target ->
        stringResource(Res.string.chat_link_open_domain, target.labelTarget)
    }
    val labelsKey = labels.joinToString(separator = "\u0000")
    return remember(targets, labelsKey) {
        labels.mapIndexed { index, label ->
            CustomAccessibilityAction(label) {
                currentOnOpenLink(targets[index].url)
                true
            }
        }
    }
}

private const val MAX_ACCESSIBLE_PATH_HINT_LENGTH = 28

/**
 * Resolves all distinct openable URLs in [textBody] in reading order so TalkBack / VoiceOver users
 * can open every link in a multi-link message, disambiguating labels when multiple links share the
 * same host.
 */
internal fun resolveAccessibleLinkTargets(textBody: MessageBodyUi.Text): List<AccessibleLinkTarget> {
    if (textBody.linkPreview == null && textBody.links.isEmpty()) return emptyList()

    val rawEntries = ArrayList<Pair<String, String>>(textBody.links.size + 1)
    val seenNormalized = HashSet<String>(textBody.links.size + 1)

    textBody.linkPreview?.let { preview ->
        seenNormalized += normalizeUrlForDedup(preview.url)
        textBody.links.firstOrNull()?.let { firstSpan -> seenNormalized += normalizeUrlForDedup(firstSpan.url) }
        rawEntries += preview.url to preview.domain
    }

    textBody.links.forEach { span ->
        if (seenNormalized.add(normalizeUrlForDedup(span.url))) {
            rawEntries += span.url to (MessageLinks.extractDisplayDomain(span.url) ?: span.url)
        }
    }

    val domainCounts = rawEntries.groupingBy { (_, domain) -> domain }.eachCount()
    return rawEntries.map { (url, domain) ->
        val label = if ((domainCounts[domain] ?: 0) > 1) {
            compactUrlLabel(url, domain)
        } else {
            domain
        }
        AccessibleLinkTarget(url = url, labelTarget = label)
    }
}

private fun normalizeUrlForDedup(url: String): String = url.trim().trimEnd('/')

private fun compactUrlLabel(url: String, domain: String): String {
    val schemeSep = url.indexOf("://")
    val afterHost = if (schemeSep >= 0) {
        val rest = url.substring(schemeSep + 3)
        val slash = rest.indexOf('/')
        if (slash >= 0) rest.substring(slash).trimEnd('/') else ""
    } else {
        ""
    }
    if (afterHost.isEmpty()) return domain
    val clipped = if (afterHost.length <= MAX_ACCESSIBLE_PATH_HINT_LENGTH) {
        afterHost
    } else {
        afterHost.substring(0, MAX_ACCESSIBLE_PATH_HINT_LENGTH - 1) + "…"
    }
    return "$domain$clipped"
}
