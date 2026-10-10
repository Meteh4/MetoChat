package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_voice_pause
import com.metoly.metochat.feature.chat.impl.resources.chat_voice_play
import com.metoly.metochat.feature.chat.impl.ui.audio.AudioPlayback
import com.metoly.metochat.feature.chat.impl.ui.audio.AudioSeekBar
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val ButtonBoxSize = 44.dp
private val ProgressStroke = 2.dp
private const val BUTTON_BOX_ALPHA = 0.15f

/**
 * An audio file: play / pause, its name, a seek bar and "1:23 · MP3 · 3.2 MB" (the position while
 * it plays). It plays in the chat's shared [playback], so starting it stops any other message.
 * While an own file uploads, the button shows the progress.
 */
@Composable
internal fun AudioFileMessage(
    messageKey: String,
    audio: MessageBodyUi.AudioFile,
    playback: AudioPlayback,
    isSending: Boolean,
    uploadProgress: Float?,
    onPrepare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isActive = playback.activeKey == messageKey
    val isPreparing = playback.preparingKey == messageKey
    val isPlaying = isActive && playback.isPlaying
    val contentColor = LocalContentColor.current

    Row(
        modifier = modifier.width(MediaBubbleWidth).padding(MetoSpacing.sm),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(ButtonBoxSize).background(contentColor.copy(alpha = BUTTON_BOX_ALPHA), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            when {
                uploadProgress != null -> CircularProgressIndicator(
                    progress = { uploadProgress },
                    color = contentColor,
                    strokeWidth = ProgressStroke,
                )
                isSending || isPreparing -> CircularProgressIndicator(
                    color = contentColor,
                    strokeWidth = ProgressStroke,
                    modifier = Modifier.size(ButtonBoxSize / 2),
                )
                else -> IconButton(onClick = { playback.toggle(messageKey, audio.durationMillis ?: 0L, onPrepare) }) {
                    Icon(
                        painter = painterResource(if (isPlaying) MetoIcons.Pause else MetoIcons.PlayArrow),
                        contentDescription = stringResource(
                            if (isPlaying) Res.string.chat_voice_pause else Res.string.chat_voice_play,
                        ),
                    )
                }
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = audio.fileName,
                style = MaterialTheme.typography.bodyMedium,
                // Keeps the extension visible: "Long song…name.mp3".
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            AudioSeekBar(
                progress = { if (playback.activeKey == messageKey) playback.progress else 0f },
                enabled = isActive,
                color = contentColor,
                onSeek = { fraction -> playback.seek(messageKey, fraction) },
                modifier = Modifier.fillMaxWidth(),
            )
            val time = if (isActive) {
                MediaFormatter.duration(playback.positionMillis)
            } else {
                audio.durationMillis?.let(MediaFormatter::duration)
            }
            val line = listOfNotNull(time, audio.details.ifEmpty { null }).joinToString(separator = " · ")
            if (line.isNotEmpty()) {
                Text(
                    text = line,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor.copy(alpha = SECONDARY_CONTENT_ALPHA),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
