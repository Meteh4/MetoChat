package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_audio_file_pause
import com.metoly.metochat.feature.chat.impl.resources.chat_audio_file_play
import com.metoly.metochat.feature.chat.impl.ui.audio.AudioPlayback
import com.metoly.metochat.feature.chat.impl.ui.audio.AudioSeekBar
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val ButtonBoxSize = MetoSpacing.touchTarget
private val ProgressStroke = MetoSpacing.xxs
private const val TRACK_ALPHA = 0.18f

/**
 * A compact audio card: a prominent play control, filename, seek track and file details. It plays
 * in the chat's shared [playback], so starting it stops any other message. While an own file uploads,
 * the leading control shows upload progress. Playback and seeking are disabled when [enabled] is false.
 */
@Composable
internal fun AudioFileMessage(
    messageKey: String,
    audio: MessageBodyUi.AudioFile,
    playback: AudioPlayback,
    isSending: Boolean,
    uploadProgress: Float?,
    enabled: Boolean = true,
    onPrepare: () -> Unit,
    shape: RoundedCornerShape,
    modifier: Modifier = Modifier,
) {
    val isActive = playback.activeKey == messageKey
    val isPreparing = playback.preparingKey == messageKey
    val isPlaying = isActive && playback.isPlaying
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val contentColor = LocalContentColor.current
    val accent = colors.primary
    val onAccent = colors.onPrimary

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
        Box(modifier = Modifier.size(ButtonBoxSize), contentAlignment = Alignment.Center) {
            when {
                uploadProgress != null -> CircularProgressIndicator(
                    progress = { uploadProgress },
                    color = accent,
                    trackColor = accent.copy(alpha = TRACK_ALPHA),
                    strokeWidth = ProgressStroke,
                    modifier = Modifier.size(ButtonBoxSize),
                )

                isSending || isPreparing -> CircularProgressIndicator(
                    color = accent,
                    trackColor = accent.copy(alpha = TRACK_ALPHA),
                    strokeWidth = ProgressStroke,
                    modifier = Modifier.size(ButtonBoxSize / 2),
                )

                else -> FilledIconButton(
                    onClick = { playback.toggle(messageKey, audio.durationMillis ?: 0L, onPrepare) },
                    enabled = enabled,
                    modifier = Modifier.size(ButtonBoxSize),
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = accent, contentColor = onAccent),
                ) {
                    AnimatedContent(
                        targetState = isPlaying,
                        transitionSpec = {
                            (scaleIn(motion.fastSpatialSpec(), initialScale = 0.7f) + fadeIn(motion.fastEffectsSpec()))
                                .togetherWith(fadeOut(motion.fastEffectsSpec()))
                        },
                        label = "audioFilePlaybackIcon",
                    ) { playing ->
                        Icon(
                            painter = painterResource(if (playing) MetoIcons.Pause else MetoIcons.PlayArrow),
                            contentDescription = stringResource(
                                if (playing) Res.string.chat_audio_file_pause else Res.string.chat_audio_file_play,
                            ),
                        )
                    }
                }
            }
        }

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
