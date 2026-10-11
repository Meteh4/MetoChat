package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import com.metoly.metochat.core.designsystem.component.MetoDropdownMenu
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_message_delete
import com.metoly.metochat.feature.chat.impl.resources.chat_message_deleted_mine
import com.metoly.metochat.feature.chat.impl.resources.chat_message_deleted_peer
import com.metoly.metochat.feature.chat.impl.resources.chat_message_failed
import com.metoly.metochat.feature.chat.impl.resources.chat_message_long_press_label
import com.metoly.metochat.feature.chat.impl.resources.chat_message_retry
import com.metoly.metochat.feature.chat.impl.resources.chat_message_unsupported
import com.metoly.metochat.feature.chat.impl.ui.audio.AudioPlayback
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.AudioFileMessage
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.DocumentRow
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.ImageAlbum
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.LocationPreview
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.MediaBubbleWidth
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.mediaContentOutline
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.PollBody
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.StickerBody
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.MessageMeta
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.ReactionChips
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.ReplyQuote
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.SECONDARY_CONTENT_ALPHA
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.UploadOverlay
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.VideoPreview
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.VoiceMessage
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageStatusUi
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private const val MAX_WIDTH_FRACTION = 0.8f
private const val SENDING_ALPHA = 0.7f
private const val HIGHLIGHT_ALPHA = 0.18f

/** A long-pressed bubble dips to this scale and springs back. */
private const val PRESSED_SCALE = 0.96f
private const val REACTIONS_ENTER_SCALE = 0.5f
private const val QUOTE_ALPHA = 0.12f
private val ReactionOverlap = MetoSpacing.xs + MetoSpacing.xxs
private val DeletedIconSize = MetoSpacing.lg
private val Round = MetoSpacing.xl
private val Joined = MetoSpacing.xs

/** Space between the bubble edge and media and attachment cards. */
private val MediaInset = MetoSpacing.xxs

// The media inset is subtracted from every outer corner, keeping its clip parallel to the bubble edge.
private fun bubbleShape(
    isMine: Boolean,
    isFirstInGroup: Boolean,
    inset: Dp = Dp.Zero,
): RoundedCornerShape {
    val round = (Round - inset).coerceAtLeast(Dp.Zero)
    val joined = (Joined - inset).coerceAtLeast(Dp.Zero)
    return when {
        isMine && isFirstInGroup -> RoundedCornerShape(topStart = round, topEnd = round, bottomEnd = joined, bottomStart = round)
        isMine -> RoundedCornerShape(topStart = round, topEnd = joined, bottomEnd = joined, bottomStart = round)
        isFirstInGroup -> RoundedCornerShape(topStart = round, topEnd = round, bottomEnd = round, bottomStart = joined)
        else -> RoundedCornerShape(topStart = joined, topEnd = round, bottomEnd = round, bottomStart = joined)
    }
}

/**
 * A chat bubble: own messages on the end side in the primary container, the peer's on the start side.
 * The body depends on the message kind; time and delivery state sit at the bottom, a quoted
 * message on top and reactions underneath.
 *
 * - Long press (anywhere, also on photos) opens the message actions; swiping towards the end
 *   replies (stored messages only).
 * - A failed own message opens Retry / Delete when tapped, and a sending one with files can be
 *   cancelled.
 *
 * Motion: the bubble resizes smoothly when it is edited or deleted, reactions and the failure
 * note expand in, and a long press briefly presses the bubble in. Nothing animates when a row
 * merely scrolls into view.
 *
 * @param peerName shown on quotes of the peer's messages.
 * @param isHighlighted tinted while its actions are open, and briefly after jumping to it from a quote.
 */
@Composable
internal fun MessageBubble(
    message: MessageItemUi,
    peerName: String,
    isHighlighted: Boolean,
    callbacks: MessageCallbacks,
    playback: AudioPlayback,
    isOpeningDocument: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val isFailed = message.status == MessageStatusUi.Failed
    val isSending = message.status == MessageStatusUi.Sending
    val isActive = message.body != MessageBodyUi.Deleted && message.body != MessageBodyUi.Unsupported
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
    val onLongPress = remember(message.key, callbacks, haptics, scope) {
        {
            haptics.longPress()
            callbacks.onOpenActions(message.key)
            scope.launch {
                pressScale.animateTo(PRESSED_SCALE, pressSpec)
                pressScale.animateTo(1f, pressSpec)
            }
            Unit
        }
    }
    // A message deleted while on screen fades to its placeholder; one already deleted is just shown.
    val wasDeleted = remember { message.body is MessageBodyUi.Deleted }
    val onReply = remember(message.key, callbacks) { { callbacks.onReply(message.key) } }
    val longPressLabel = stringResource(Res.string.chat_message_long_press_label)
    val highlight by animateColorAsState(
        targetValue = if (isHighlighted) colors.primary.copy(alpha = HIGHLIGHT_ALPHA) else Color.Transparent,
        animationSpec = motion.defaultEffectsSpec(),
        label = "highlight",
    )

    SwipeToReply(
        enabled = message.messageId != null && isActive,
        onReply = onReply,
        // The tint is read while drawing: the highlight animation does not recompose the row.
        modifier = modifier
            .fillMaxWidth()
            .drawBehind { drawRect(highlight) }
            .padding(top = if (message.isFirstInGroup) MetoSpacing.sm else MetoSpacing.xxs),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = if (message.isMine) Arrangement.End else Arrangement.Start,
        ) {
            Box(
                modifier = Modifier.fillMaxWidth(MAX_WIDTH_FRACTION),
                contentAlignment = if (message.isMine) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                Column(horizontalAlignment = if (message.isMine) Alignment.End else Alignment.Start) {
                    Surface(
                        onClick = { isMenuOpen = true },
                        enabled = isFailed,
                        shape = bubbleShape(message.isMine, message.isFirstInGroup),
                        color = if (isSending && message.body is MessageBodyUi.Text) container.copy(alpha = SENDING_ALPHA) else container,
                        contentColor = content,
                        modifier = Modifier
                            .graphicsLayer {
                                scaleX = pressScale.value
                                scaleY = pressScale.value
                            }
                            .animateContentSize(motion.defaultSpatialSpec())
                            .longPressAnywhere(enabled = true, onLongPress = onLongPress)
                            .semantics {
                                onLongClick(label = longPressLabel) {
                                    onLongPress()
                                    true
                                }
                            },
                    ) {
                        val reply = message.reply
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
                                        onClick = { callbacks.onOpenQuote(reply.messageId) },
                                    )
                                }
                            },
                            bodyHasFixedWidth = message.body.hasFixedWidth(),
                        ) {
                            BubbleBody(
                                message = message,
                                callbacks = callbacks,
                                playback = playback,
                                isOpeningDocument = isOpeningDocument,
                                // A failed message only opens its menu.
                                interactive = !isFailed,
                                contentColor = content,
                                fadesInDeletion = !wasDeleted,
                            )
                        }
                    }
                    AnimatedVisibility(
                        visible = message.reactions.isNotEmpty(),
                        enter = expandVertically(motion.fastSpatialSpec(), expandFrom = Alignment.Top) +
                            scaleIn(
                                motion.fastSpatialSpec(),
                                initialScale = REACTIONS_ENTER_SCALE,
                                transformOrigin = TransformOrigin(if (message.isMine) 1f else 0f, 0f),
                            ) +
                            fadeIn(motion.fastEffectsSpec()),
                        exit = shrinkVertically(motion.fastSpatialSpec(), shrinkTowards = Alignment.Top) + fadeOut(motion.fastEffectsSpec()),
                        // Overlaps the bubble edge a little, like a sticker.
                        modifier = Modifier.offset(y = -ReactionOverlap),
                    ) {
                        ReactionChips(
                            reactions = message.reactions,
                            enabled = message.messageId != null,
                            onToggle = { emoji -> message.messageId?.let { callbacks.onToggleReaction(it, emoji) } },
                            modifier = Modifier.padding(horizontal = MetoSpacing.sm),
                        )
                    }
                    AnimatedVisibility(
                        visible = isFailed,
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
                    MetoDropdownMenu(expanded = isMenuOpen, onDismissRequest = { isMenuOpen = false }) {
                        item(Res.string.chat_message_retry) { callbacks.onRetry(message.clientId) }
                        item(Res.string.chat_message_delete, isDestructive = true) { callbacks.onDelete(message.clientId) }
                    }
                }
            }
        }
    }
}

/** Photos, videos, files and maps have a set width; the quote above them follows it. */
private fun MessageBodyUi.hasFixedWidth(): Boolean = when (this) {
    is MessageBodyUi.Images, is MessageBodyUi.Video, is MessageBodyUi.AudioFile, is MessageBodyUi.Document,
    is MessageBodyUi.Location, is MessageBodyUi.Sticker, is MessageBodyUi.Poll,
    -> true
    is MessageBodyUi.Text, is MessageBodyUi.Audio, MessageBodyUi.Unsupported, MessageBodyUi.Deleted -> false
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

@Composable
private fun BubbleBody(
    message: MessageItemUi,
    callbacks: MessageCallbacks,
    playback: AudioPlayback,
    isOpeningDocument: Boolean,
    interactive: Boolean,
    contentColor: Color,
    fadesInDeletion: Boolean,
) {
    val isSending = message.status == MessageStatusUi.Sending
    val mediaShape = bubbleShape(message.isMine, message.isFirstInGroup, MediaInset)
    val onCancel = { callbacks.onDelete(message.clientId) }
    val uploadOverlay: (@Composable () -> Unit)? = if (isSending) {
        { UploadOverlay(progress = message.uploadProgress, onCancel = onCancel) }
    } else {
        null
    }

    when (val body = message.body) {
        is MessageBodyUi.Text -> Column(modifier = Modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm)) {
            Text(text = body.text, style = MaterialTheme.typography.bodyLarge)
            MessageMeta(message.time, message.status, message.isEdited, contentColor, Modifier.align(Alignment.End), isStarred = message.isStarred)
        }

        is MessageBodyUi.Images -> MediaColumn(message, body.caption, contentColor) {
            Box(contentAlignment = Alignment.Center) {
                ImageAlbum(
                    images = body.images,
                    enabled = interactive,
                    onOpen = { index -> callbacks.onOpenMedia(message.clientId, index) },
                    modifier = Modifier.mediaContentOutline(mediaShape).clip(mediaShape),
                )
                uploadOverlay?.invoke()
            }
        }

        is MessageBodyUi.Video -> MediaColumn(message, body.caption, contentColor) {
            VideoPreview(
                video = body,
                enabled = interactive && !isSending,
                onOpen = { callbacks.onOpenMedia(message.clientId, 0) },
                modifier = Modifier.mediaContentOutline(mediaShape).clip(mediaShape),
                overlay = uploadOverlay,
            )
        }

        is MessageBodyUi.Audio -> Column(modifier = Modifier.padding(MetoSpacing.sm)) {
            VoiceMessage(
                messageKey = message.key,
                audio = body,
                playback = playback,
                isSending = isSending,
                onPrepare = { callbacks.onPrepareAudio(message.key, body.source) },
                shape = bubbleShape(message.isMine, message.isFirstInGroup, MetoSpacing.sm),
            )
            MessageMeta(message.time, message.status, message.isEdited, contentColor, Modifier.align(Alignment.End), isStarred = message.isStarred)
        }

        is MessageBodyUi.AudioFile -> Column(modifier = Modifier.padding(MediaInset)) {
            AudioFileMessage(
                messageKey = message.key,
                audio = body,
                playback = playback,
                isSending = isSending,
                uploadProgress = message.uploadProgress,
                onPrepare = { callbacks.onPrepareAudio(message.key, body.source) },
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

        is MessageBodyUi.Document -> Column(modifier = Modifier.padding(MediaInset)) {
            DocumentRow(
                document = body,
                isBusy = isOpeningDocument || (isSending && message.uploadProgress == null),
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

        is MessageBodyUi.Sticker -> StickerBody(
            message = message,
            sticker = body.sticker,
            contentColor = contentColor,
            overlay = uploadOverlay,
            stickerAsset = callbacks.stickerAssetForMessage(message.key),
            isScreenVisible = callbacks.isScreenVisible(),
            onLoadStickerAsset = callbacks.onLoadStickerAsset,
            onUnloadStickerAsset = callbacks.onUnloadStickerAsset,
        )
        is MessageBodyUi.Poll -> PollBody(
            message = message,
            poll = body.poll,
            contentColor = contentColor,
            onVote = { optionIds -> message.messageId?.let { callbacks.onVotePoll(it, optionIds) } },
        )

        is MessageBodyUi.Location -> MediaColumn(message, caption = null, contentColor) {
            LocationPreview(
                location = body,
                enabled = interactive,
                onOpen = { callbacks.onOpenLocation(body.latitude, body.longitude, body.label) },
                modifier = Modifier.mediaContentOutline(mediaShape).clip(mediaShape),
            )
        }

        MessageBodyUi.Deleted -> DeletedBody(message.isMine, message.time, contentColor, fadesIn = fadesInDeletion)

        MessageBodyUi.Unsupported -> Column(modifier = Modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm)) {
            Text(
                text = stringResource(Res.string.chat_message_unsupported),
                style = MaterialTheme.typography.bodyMedium,
                fontStyle = FontStyle.Italic,
            )
            MessageMeta(message.time, message.status, message.isEdited, contentColor, Modifier.align(Alignment.End), isStarred = message.isStarred)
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

/** "This message was deleted"; [fadesIn] when the message was deleted while on screen (read once). */
@Composable
private fun DeletedBody(isMine: Boolean, time: String, contentColor: Color, fadesIn: Boolean) {
    val alpha = remember { Animatable(if (fadesIn) 0f else 1f) }
    val spec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    LaunchedEffect(alpha) {
        if (alpha.value < 1f) alpha.animateTo(1f, spec)
    }
    Column(
        modifier = Modifier
            .graphicsLayer { this.alpha = alpha.value }
            .padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm),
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
