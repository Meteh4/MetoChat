package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_voice_pause
import com.metoly.metochat.feature.chat.impl.resources.chat_voice_play
import com.metoly.metochat.feature.chat.impl.ui.audio.VoicePlayback
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import kotlinx.collections.immutable.ImmutableList
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val VoiceWidth = 240.dp
private val WaveformHeight = 28.dp
private val ButtonSize = 40.dp
private val ProgressStroke = 2.dp
private const val UNPLAYED_ALPHA = 0.4f
private const val MIN_BAR_FRACTION = 0.12f
private const val FALLBACK_BARS = 32

/**
 * A voice message: play / pause, its waveform (filling as it plays; tap to jump) and its length
 * (the position while playing). Only the bubble that plays redraws during playback.
 */
@Composable
internal fun VoiceMessage(
    messageKey: String,
    audio: MessageBodyUi.Audio,
    playback: VoicePlayback,
    isSending: Boolean,
    onPrepare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isActive = playback.activeKey == messageKey
    val isPreparing = playback.preparingKey == messageKey
    val isPlaying = isActive && playback.isPlaying
    val color = LocalContentColor.current

    Row(
        modifier = modifier.width(VoiceWidth).padding(end = MetoSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(ButtonSize), contentAlignment = Alignment.Center) {
            if (isPreparing || isSending) {
                CircularProgressIndicator(color = color, strokeWidth = ProgressStroke, modifier = Modifier.size(ButtonSize / 2))
            } else {
                IconButton(onClick = { playback.toggle(messageKey, audio.durationMillis, onPrepare) }) {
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
            Waveform(
                bars = audio.waveform,
                progress = { if (playback.activeKey == messageKey) playback.progress else 0f },
                playedColor = color,
                onSeek = { fraction -> playback.seek(messageKey, fraction) },
                modifier = Modifier.fillMaxWidth().height(WaveformHeight),
            )
            Text(
                text = MediaFormatter.duration(if (isActive) playback.positionMillis else audio.durationMillis),
                style = MaterialTheme.typography.labelSmall,
                color = color.copy(alpha = SECONDARY_CONTENT_ALPHA),
            )
        }
    }
}

/** Loudness bars; [progress] is read while drawing only, so playback never recomposes. */
@Composable
private fun Waveform(
    bars: ImmutableList<Int>,
    progress: () -> Float,
    playedColor: Color,
    onSeek: (fraction: Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val unplayedColor = playedColor.copy(alpha = UNPLAYED_ALPHA)
    val currentOnSeek by rememberUpdatedState(onSeek)
    Canvas(
        modifier = modifier.pointerInput(Unit) {
            detectTapGestures { offset -> currentOnSeek(offset.x / size.width) }
        },
    ) {
        val count = if (bars.isEmpty()) FALLBACK_BARS else bars.size
        val slot = size.width / count
        val barWidth = slot * BAR_WIDTH_FRACTION
        val playedUntil = progress() * size.width
        for (index in 0 until count) {
            val level = if (bars.isEmpty()) 0f else bars[index] / MAX_LEVEL
            val height = size.height * level.coerceAtLeast(MIN_BAR_FRACTION)
            val left = index * slot + (slot - barWidth) / 2
            drawRoundRect(
                color = if (left < playedUntil) playedColor else unplayedColor,
                topLeft = Offset(left, (size.height - height) / 2),
                size = Size(barWidth, height),
                cornerRadius = CornerRadius(barWidth / 2),
            )
        }
    }
}

private const val BAR_WIDTH_FRACTION = 0.6f
private const val MAX_LEVEL = 100f
