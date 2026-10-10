package com.metoly.metochat.feature.chat.impl.ui.audio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

private val TouchHeight = 24.dp
private val TrackHeight = 4.dp
private val ThumbRadius = 6.dp
private const val UNPLAYED_ALPHA = 0.3f

/**
 * The played part of an audio file, as a line with a knob. Tap or drag to jump (when [enabled]).
 *
 * [progress] (0..1) is read while drawing only, so playback redraws the bar without recomposing
 * anything; while dragging, the knob follows the finger and [onSeek] is called on release.
 */
@Composable
internal fun AudioSeekBar(
    progress: () -> Float,
    enabled: Boolean,
    color: Color,
    onSeek: (fraction: Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val currentOnSeek by rememberUpdatedState(onSeek)
    Canvas(
        modifier = modifier
            .height(TouchHeight)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset -> currentOnSeek((offset.x / size.width).coerceIn(0f, 1f)) }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { offset -> dragFraction = (offset.x / size.width).coerceIn(0f, 1f) },
                    onDragEnd = {
                        dragFraction?.let(currentOnSeek)
                        dragFraction = null
                    },
                    onDragCancel = { dragFraction = null },
                ) { change, _ ->
                    change.consume()
                    dragFraction = (change.position.x / size.width).coerceIn(0f, 1f)
                }
            },
    ) {
        val thumbRadius = ThumbRadius.toPx()
        val trackHeight = TrackHeight.toPx()
        val start = thumbRadius
        val width = (size.width - 2 * thumbRadius).coerceAtLeast(0f)
        val centerY = size.height / 2
        val fraction = (dragFraction ?: progress()).coerceIn(0f, 1f)
        val playedUntil = start + width * fraction
        val corner = CornerRadius(trackHeight / 2)
        drawRoundRect(
            color = color.copy(alpha = UNPLAYED_ALPHA),
            topLeft = Offset(start, centerY - trackHeight / 2),
            size = Size(width, trackHeight),
            cornerRadius = corner,
        )
        drawRoundRect(
            color = color,
            topLeft = Offset(start, centerY - trackHeight / 2),
            size = Size(playedUntil - start, trackHeight),
            cornerRadius = corner,
        )
        drawCircle(color = color, radius = thumbRadius, center = Offset(playedUntil, centerY))
    }
}
