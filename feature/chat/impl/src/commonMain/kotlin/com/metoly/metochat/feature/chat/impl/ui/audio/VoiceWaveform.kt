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
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_audio_seek_backward
import com.metoly.metochat.feature.chat.impl.resources.chat_audio_seek_forward
import com.metoly.metochat.feature.chat.impl.resources.chat_voice_seek_position
import kotlinx.collections.immutable.ImmutableList
import org.jetbrains.compose.resources.stringResource

private const val UNPLAYED_ALPHA = 0.4f
private const val MIN_BAR_FRACTION = 0.12f
private const val WAVEFORM_HEIGHT_FRACTION = 0.6f
private const val SEEK_STEP = 0.1f
private const val FALLBACK_BARS = 32

/**
 * The loudness bars of a voice message, filled up to [progress] (0..1); a tap jumps there.
 * [progress] is read while drawing and only when an accessibility seek action is invoked, so playback never recomposes.
 */
@Composable
internal fun VoiceWaveform(
    bars: ImmutableList<Int>,
    progress: () -> Float,
    playedColor: Color,
    enabled: Boolean,
    waveformHeightFraction: Float = WAVEFORM_HEIGHT_FRACTION,
    onSeek: (fraction: Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val unplayedColor = playedColor.copy(alpha = UNPLAYED_ALPHA)
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentProgress by rememberUpdatedState(progress)
    val progressDescription = stringResource(Res.string.chat_voice_seek_position)
    val seekBackwardLabel = stringResource(Res.string.chat_audio_seek_backward)
    val seekForwardLabel = stringResource(Res.string.chat_audio_seek_forward)
    Canvas(
        modifier = modifier
            .semantics {
                contentDescription = progressDescription
                customActions = if (enabled) {
                    listOf(
                        CustomAccessibilityAction(seekBackwardLabel) {
                            currentOnSeek((currentProgress().coerceIn(0f, 1f) - SEEK_STEP).coerceAtLeast(0f))
                            true
                        },
                        CustomAccessibilityAction(seekForwardLabel) {
                            currentOnSeek((currentProgress().coerceIn(0f, 1f) + SEEK_STEP).coerceAtMost(1f))
                            true
                        },
                    )
                } else {
                    emptyList()
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset -> currentOnSeek(offset.x / size.width) }
            },
    ) {
        val count = if (bars.isEmpty()) FALLBACK_BARS else bars.size
        val slot = size.width / count
        val barWidth = slot * BAR_WIDTH_FRACTION
        val playedUntil = progress() * size.width
        val waveformHeight = size.height * waveformHeightFraction.coerceIn(0f, 1f)
        for (index in 0 until count) {
            val level = if (bars.isEmpty()) 0f else bars[index] / MAX_LEVEL
            val height = waveformHeight * level.coerceAtLeast(MIN_BAR_FRACTION)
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
