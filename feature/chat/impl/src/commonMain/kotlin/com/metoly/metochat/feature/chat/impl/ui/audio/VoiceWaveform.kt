package com.metoly.metochat.feature.chat.impl.ui.audio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.collections.immutable.ImmutableList

private const val UNPLAYED_ALPHA = 0.4f
private const val MIN_BAR_FRACTION = 0.12f
private const val FALLBACK_BARS = 32

/**
 * The loudness bars of a voice message, filled up to [progress] (0..1); a tap jumps there.
 * [progress] is read while drawing only, so playback never recomposes.
 */
@Composable
internal fun VoiceWaveform(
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
