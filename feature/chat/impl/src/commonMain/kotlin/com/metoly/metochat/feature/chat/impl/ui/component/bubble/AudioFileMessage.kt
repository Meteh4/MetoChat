package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_audio_file_download
import com.metoly.metochat.feature.chat.impl.resources.chat_audio_file_pause
import com.metoly.metochat.feature.chat.impl.resources.chat_audio_file_play
import com.metoly.metochat.feature.chat.impl.ui.audio.AudioPlayback
import com.metoly.metochat.feature.chat.impl.ui.audio.AudioSeekBar
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloads
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import org.jetbrains.compose.resources.stringResource

/**
 * A compact audio card: its control, filename, seek track and file details. It plays in the chat's
 * shared [playback], so starting it stops any other message.
 *
 * The control shows the file's own journey ([AudioControlButton]): the upload while the user's file
 * is on its way out, the download until somebody else's file is on this device, the progress of
 * that download, and the play button once the file is here. A file of the user's own ([isOwn])
 * plays straight away. Playback and seeking stop when [enabled] is false.
 */
@Composable
internal fun AudioFileMessage(
    messageKey: String,
    audio: MessageBodyUi.AudioFile,
    downloads: MediaDownloads,
    playback: AudioPlayback,
    isSending: Boolean,
    uploadProgress: Float?,
    onDownload: () -> Unit,
    onPrepare: () -> Unit,
    isOwn: Boolean,
    shape: RoundedCornerShape,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val isActive = playback.activeKey == messageKey
    val isPreparing = playback.preparingKey == messageKey
    val isPlaying = isActive && playback.isPlaying
    val colors = MaterialTheme.colorScheme
    val contentColor = LocalContentColor.current
    val accent = colors.primary

    Row(
        modifier = modifier
            .width(MediaBubbleWidth)
            .mediaContentOutline(shape)
            .clip(shape)
            .background(colors.surfaceContainerLow)
            .padding(MetoSpacing.sm),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AudioControlButton(
            download = downloads.stateOf(audio.source),
            isPlaying = isPlaying,
            enabled = enabled,
            words = AudioControlWords(
                download = stringResource(Res.string.chat_audio_file_download),
                play = stringResource(Res.string.chat_audio_file_play),
                pause = stringResource(Res.string.chat_audio_file_pause),
            ),
            onDownload = onDownload,
            isOwn = isOwn,
            onPlay = { playback.toggle(messageKey, audio.durationMillis ?: 0L, onPrepare) },
            uploadProgress = uploadProgress,
            isBusy = isSending || isPreparing,
        )

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs)) {
            Text(
                text = audio.fileName,
                style = MaterialTheme.typography.titleSmall,
                // Keeps the extension visible: "Long song…name.mp3".
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            AudioSeekBar(
                progress = { if (playback.activeKey == messageKey) playback.progress else 0f },
                enabled = enabled && isActive,
                color = accent,
                onSeek = { fraction -> playback.seek(messageKey, fraction) },
                modifier = Modifier.fillMaxWidth(),
            )
            val duration = audio.durationMillis?.let(MediaFormatter::duration)
            val position = when {
                isActive && duration != null -> "${MediaFormatter.duration(playback.positionMillis)} / $duration"
                isActive -> MediaFormatter.duration(playback.positionMillis)
                else -> duration
            }
            val details = listOfNotNull(position, audio.details.ifEmpty { null }).joinToString(separator = " · ")
            if (details.isNotEmpty()) {
                Text(
                    text = details,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor.copy(alpha = SECONDARY_CONTENT_ALPHA),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
