package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import com.metoly.metochat.feature.chat.impl.resources.chat_voice_pause
import com.metoly.metochat.feature.chat.impl.resources.chat_voice_play
import com.metoly.metochat.feature.chat.impl.ui.audio.AudioPlayback
import com.metoly.metochat.feature.chat.impl.ui.audio.VoiceWaveform
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val VoiceWidth = MetoSpacing.messageMediaWidth - MetoSpacing.xxl
private val WaveformHeight = MetoSpacing.touchTarget
private val ButtonSize = MetoSpacing.touchTarget
private val ProgressStroke = MetoSpacing.xxs
private const val ICON_ENTER_SCALE = 0.7f
private const val TRACK_ALPHA = 0.18f

/**
 * A voice message with a prominent play control, live waveform and elapsed / total time. Only the
 * bubble that plays redraws during playback. Playback and seeking are disabled when [enabled] is false.
 */
@Composable
internal fun VoiceMessage(
    messageKey: String,
    audio: MessageBodyUi.Audio,
    playback: AudioPlayback,
    isSending: Boolean,
    enabled: Boolean = true,
    onPrepare: () -> Unit,
    shape: RoundedCornerShape,
    modifier: Modifier = Modifier,
) {
    val isActive = playback.activeKey == messageKey
    val isPreparing = playback.preparingKey == messageKey
    val isPlaying = isActive && playback.isPlaying
    val colors = MaterialTheme.colorScheme
    val contentColor = LocalContentColor.current
    val motion = MaterialTheme.motionScheme

    Row(
        modifier = modifier
            .width(VoiceWidth)
            .mediaContentOutline(shape)
            .clip(shape)
            .background(colors.surfaceContainerLow)
            .padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(ButtonSize), contentAlignment = Alignment.Center) {
            if (isPreparing || isSending) {
                CircularProgressIndicator(
                    color = colors.primary,
                    trackColor = colors.primary.copy(alpha = TRACK_ALPHA),
                    strokeWidth = ProgressStroke,
                    modifier = Modifier.size(ButtonSize / 2),
                )
            } else {
                FilledIconButton(
                    onClick = { playback.toggle(messageKey, audio.durationMillis, onPrepare) },
                    enabled = enabled,
                    modifier = Modifier.size(ButtonSize),
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = colors.primary,
                        contentColor = colors.onPrimary,
                    ),
                ) {
                    AnimatedContent(
                        targetState = isPlaying,
                        transitionSpec = {
                            (scaleIn(motion.fastSpatialSpec(), initialScale = ICON_ENTER_SCALE) + fadeIn(motion.fastEffectsSpec()))
                                .togetherWith(fadeOut(motion.fastEffectsSpec()))
                        },
                        label = "voicePlaybackIcon",
                    ) { playing ->
                        Icon(
                            painter = painterResource(if (playing) MetoIcons.Pause else MetoIcons.PlayArrow),
                            contentDescription = stringResource(
                                if (playing) Res.string.chat_voice_pause else Res.string.chat_voice_play,
                            ),
                        )
                    }
                }
            }
        }

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs)) {
            VoiceWaveform(
                bars = audio.waveform,
                progress = { if (playback.activeKey == messageKey) playback.progress else 0f },
                playedColor = colors.primary,
                enabled = enabled && isActive,
                onSeek = { fraction -> playback.seek(messageKey, fraction) },
                modifier = Modifier.fillMaxWidth().height(WaveformHeight),
            )
            val total = MediaFormatter.duration(audio.durationMillis)
            val position = if (isActive) "${MediaFormatter.duration(playback.positionMillis)} / $total" else total
            AnimatedContent(
                targetState = position,
                transitionSpec = {
                    (
                        slideInVertically(motion.fastSpatialSpec()) { height -> height / 4 } +
                            fadeIn(motion.fastEffectsSpec())
                        ).togetherWith(
                        slideOutVertically(motion.fastSpatialSpec()) { height -> -height / 4 } +
                            fadeOut(motion.fastEffectsSpec()),
                    )
                },
                label = "voicePosition",
            ) { label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor.copy(alpha = SECONDARY_CONTENT_ALPHA),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
