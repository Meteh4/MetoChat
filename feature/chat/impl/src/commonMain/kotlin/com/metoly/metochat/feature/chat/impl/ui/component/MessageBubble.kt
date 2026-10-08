package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.api.MediaViewerItem
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_message_delete
import com.metoly.metochat.feature.chat.impl.resources.chat_message_failed
import com.metoly.metochat.feature.chat.impl.resources.chat_message_retry
import com.metoly.metochat.feature.chat.impl.resources.chat_message_unsupported
import com.metoly.metochat.feature.chat.impl.ui.audio.VoicePlayback
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.DocumentRow
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.ImageAlbum
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.LocationPreview
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.MediaBubbleWidth
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.MessageMeta
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.UploadOverlay
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.VideoPreview
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.VoiceMessage
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageStatusUi
import org.jetbrains.compose.resources.stringResource

private const val MAX_WIDTH_FRACTION = 0.8f
private const val SENDING_ALPHA = 0.7f
private val Round = 18.dp
private val Joined = 4.dp

/** Space between the bubble edge and photos, videos and maps. */
private val MediaInset = 3.dp
private val MediaCorner = Round - MediaInset

// On the sender's side the bottom corner is tight (the "tail", or the joint to the next bubble),
// and so is the top corner unless the bubble starts a group.
private val MineFirst = RoundedCornerShape(topStart = Round, topEnd = Round, bottomEnd = Joined, bottomStart = Round)
private val MineFollowing = RoundedCornerShape(topStart = Round, topEnd = Joined, bottomEnd = Joined, bottomStart = Round)
private val PeerFirst = RoundedCornerShape(topStart = Round, topEnd = Round, bottomEnd = Round, bottomStart = Joined)
private val PeerFollowing = RoundedCornerShape(topStart = Joined, topEnd = Round, bottomEnd = Round, bottomStart = Joined)
private val MediaShape = RoundedCornerShape(MediaCorner)

private fun bubbleShape(isMine: Boolean, isFirstInGroup: Boolean): RoundedCornerShape = when {
    isMine && isFirstInGroup -> MineFirst
    isMine -> MineFollowing
    isFirstInGroup -> PeerFirst
    else -> PeerFollowing
}

/**
 * A chat bubble: own messages on the end side in the primary color, the peer's on the start side.
 * The body depends on the message kind; time and delivery state sit at the bottom. A failed own
 * message opens Retry / Delete when tapped, and a sending one with files can be cancelled.
 */
@Composable
internal fun MessageBubble(
    message: MessageItemUi,
    callbacks: MessageCallbacks,
    playback: VoicePlayback,
    isOpeningDocument: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val isFailed = message.status == MessageStatusUi.Failed
    val isSending = message.status == MessageStatusUi.Sending
    val container = if (message.isMine) colors.primary else colors.surfaceContainerHigh
    val content = if (message.isMine) colors.onPrimary else colors.onSurface
    var isMenuOpen by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = if (message.isFirstInGroup) MetoSpacing.sm else MetoSpacing.xxs),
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
                ) {
                    BubbleBody(
                        message = message,
                        callbacks = callbacks,
                        playback = playback,
                        isOpeningDocument = isOpeningDocument,
                        // A failed message only opens its menu.
                        interactive = !isFailed,
                        contentColor = content,
                    )
                }
                if (isFailed) {
                    Text(
                        text = stringResource(Res.string.chat_message_failed),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.error,
                        modifier = Modifier.padding(top = MetoSpacing.xxs, end = MetoSpacing.xs),
                    )
                }
                DropdownMenu(expanded = isMenuOpen, onDismissRequest = { isMenuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.chat_message_retry)) },
                        onClick = {
                            isMenuOpen = false
                            callbacks.onRetry(message.clientId)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.chat_message_delete), color = colors.error) },
                        onClick = {
                            isMenuOpen = false
                            callbacks.onDelete(message.clientId)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun BubbleBody(
    message: MessageItemUi,
    callbacks: MessageCallbacks,
    playback: VoicePlayback,
    isOpeningDocument: Boolean,
    interactive: Boolean,
    contentColor: Color,
) {
    val isSending = message.status == MessageStatusUi.Sending
    val onCancel = { callbacks.onDelete(message.clientId) }
    val uploadOverlay: (@Composable () -> Unit)? = if (isSending) {
        { UploadOverlay(progress = message.uploadProgress, onCancel = onCancel) }
    } else {
        null
    }

    when (val body = message.body) {
        is MessageBodyUi.Text -> Column(modifier = Modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm)) {
            Text(text = body.text, style = MaterialTheme.typography.bodyLarge)
            MessageMeta(message.time, message.status, contentColor, Modifier.align(Alignment.End))
        }

        is MessageBodyUi.Images -> MediaColumn(message, body.caption, contentColor) {
            Box(contentAlignment = Alignment.Center) {
                ImageAlbum(
                    images = body.images,
                    enabled = interactive,
                    onOpen = { index ->
                        callbacks.onOpenMedia(body.images.map { MediaViewerItem.Image(it.source) }, index)
                    },
                    modifier = Modifier.clip(MediaShape),
                )
                uploadOverlay?.invoke()
            }
        }

        is MessageBodyUi.Video -> MediaColumn(message, body.caption, contentColor) {
            VideoPreview(
                video = body,
                enabled = interactive && !isSending,
                onOpen = { callbacks.onOpenMedia(listOf(MediaViewerItem.Video(body.source, body.thumbnail)), 0) },
                modifier = Modifier.clip(MediaShape),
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
            )
            MessageMeta(message.time, message.status, contentColor, Modifier.align(Alignment.End))
        }

        is MessageBodyUi.Document -> Column(modifier = Modifier.padding(MediaInset)) {
            DocumentRow(
                document = body,
                isBusy = isOpeningDocument || (isSending && message.uploadProgress == null),
                uploadProgress = message.uploadProgress,
                enabled = interactive,
                onOpen = { callbacks.onOpenDocument(message.key, body.source, body.fileName) },
            )
            Caption(body.caption)
            MessageMeta(
                message.time,
                message.status,
                contentColor,
                Modifier.align(Alignment.End).padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xxs),
            )
        }

        is MessageBodyUi.Location -> MediaColumn(message, caption = null, contentColor) {
            LocationPreview(
                location = body,
                enabled = interactive,
                onOpen = { callbacks.onOpenLocation(body.latitude, body.longitude, body.label) },
                modifier = Modifier.clip(MediaShape),
            )
        }

        MessageBodyUi.Unsupported -> Column(modifier = Modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm)) {
            Text(
                text = stringResource(Res.string.chat_message_unsupported),
                style = MaterialTheme.typography.bodyMedium,
                fontStyle = FontStyle.Italic,
            )
            MessageMeta(message.time, message.status, contentColor, Modifier.align(Alignment.End))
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
            contentColor,
            Modifier.align(Alignment.End).padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xxs),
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
