@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.composer

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_recording_cancel
import com.metoly.metochat.feature.chat.impl.resources.chat_recording_description
import com.metoly.metochat.feature.chat.impl.ui.model.RecordingUi
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val BarHeight = 56.dp
private val DotSize = 10.dp
private val MeterHeight = 28.dp
private const val METER_BARS = 32
private const val BUFFER_SLOTS = METER_BARS + 1
private const val MIN_LEVEL = 0.10f
private const val BAR_WIDTH_FRACTION = 0.58f
private const val BLINK_MILLIS = 600
private const val DEFAULT_INTERVAL_NANOS = 40_000_000f
private const val MIN_INTERVAL_NANOS = 16_000_000f
private const val MAX_INTERVAL_NANOS = 160_000_000f
private const val INTERVAL_SMOOTHING = 0.25f
private const val HEIGHT_SMOOTHING = 0.32f
private const val EDGE_FADE_SLOTS = 2.5f
private const val HEAD_GLOW_ALPHA = 0.22f

/**
 * Shown inside the message field, in place of the text, while recording: cancel, a blinking dot,
 * the elapsed time and a live 60/120fps scrolling input meter. [recording] is read by the timer and
 * the meter only, so updates never recompose the rest of the screen.
 */
@Composable
internal fun RecordingBar(recording: () -> RecordingUi?, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val description = stringResource(Res.string.chat_recording_description)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = BarHeight)
            .padding(start = MetoSpacing.xs, end = MetoSpacing.sm)
            .semantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onCancel) {
            Icon(
                painter = painterResource(MetoIcons.Delete),
                contentDescription = stringResource(Res.string.chat_recording_cancel),
                tint = MaterialTheme.colorScheme.error,
            )
        }
        BlinkingDot()
        RecordingTimer(recording)
        LevelMeter(recording = recording, modifier = Modifier.weight(1f).height(MeterHeight))
    }
}

/** Its own restart scope: the timer ticks without recomposing the bar. */
@Composable
private fun RecordingTimer(recording: () -> RecordingUi?) {
    Text(
        text = MediaFormatter.duration(recording()?.elapsedMillis ?: 0L),
        style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"),
    )
}

@Composable
private fun BlinkingDot() {
    val transition = rememberInfiniteTransition(label = "recording")
    val alpha = transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.2f,
        animationSpec = infiniteRepeatable(tween(BLINK_MILLIS, easing = LinearEasing), RepeatMode.Reverse),
        label = "dot",
    )
    Box(
        modifier = Modifier
            .size(DotSize)
            .graphicsLayer { this.alpha = alpha.value }
            .background(MaterialTheme.colorScheme.error, CircleShape),
    )
}

/**
 * Continuous frame-interpolated waveform meter: new microphone samples enter from the right and
 * glide smoothly to the left on every display frame (`withFrameNanos`) while bar heights ease
 * toward their target levels without discrete 10Hz jumps.
 */
@Composable
private fun LevelMeter(recording: () -> RecordingUi?, modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.primary
    val currentRecording by rememberUpdatedState(recording)
    val displayedHeights = remember { FloatArray(BUFFER_SLOTS) { MIN_LEVEL } }
    var subSlotPhase by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        var lastElapsedMillis = -1L
        var lastSampleNanos = 0L
        var intervalNanos = DEFAULT_INTERVAL_NANOS
        while (true) {
            withFrameNanos { frameNanos ->
                val snap = currentRecording()
                val levels = snap?.levels.orEmpty()
                val elapsed = snap?.elapsedMillis ?: -1L
                if (elapsed != lastElapsedMillis) {
                    if (lastSampleNanos != 0L && elapsed > lastElapsedMillis) {
                        val delta = (frameNanos - lastSampleNanos).toFloat().coerceIn(MIN_INTERVAL_NANOS, MAX_INTERVAL_NANOS)
                        intervalNanos += (delta - intervalNanos) * INTERVAL_SMOOTHING
                    }
                    lastElapsedMillis = elapsed
                    lastSampleNanos = frameNanos
                    for (i in 0 until METER_BARS) {
                        displayedHeights[i] = displayedHeights[i + 1]
                    }
                    val newestTarget = (levels.lastOrNull() ?: 0f).coerceIn(MIN_LEVEL, 1f)
                    displayedHeights[METER_BARS] = displayedHeights[METER_BARS - 1] +
                        (newestTarget - displayedHeights[METER_BARS - 1]) * 0.5f
                }
                val missing = BUFFER_SLOTS - levels.size
                for (i in 0 until BUFFER_SLOTS) {
                    val raw = levels.getOrNull(i - missing) ?: 0f
                    val target = raw.coerceIn(MIN_LEVEL, 1f)
                    displayedHeights[i] += (target - displayedHeights[i]) * HEIGHT_SMOOTHING
                }
                subSlotPhase = if (lastSampleNanos == 0L) {
                    0f
                } else {
                    ((frameNanos - lastSampleNanos).toFloat() / intervalNanos).coerceIn(0f, 1f)
                }
            }
        }
    }

    Canvas(modifier = modifier) {
        drawSmoothMeterBars(displayedHeights, subSlotPhase, color)
    }
}

private fun DrawScope.drawSmoothMeterBars(
    displayedHeights: FloatArray,
    subSlotPhase: Float,
    color: Color,
) {
    val slot = size.width / METER_BARS
    val barWidth = slot * BAR_WIDTH_FRACTION
    val corner = CornerRadius(barWidth / 2f, barWidth / 2f)

    val glowRadius = size.height * 0.85f
    drawCircle(
        brush = Brush.radialGradient(
            0f to color.copy(alpha = HEAD_GLOW_ALPHA),
            1f to Color.Transparent,
            center = Offset(size.width - slot, size.height / 2f),
            radius = glowRadius,
        ),
        radius = glowRadius,
        center = Offset(size.width - slot, size.height / 2f),
    )

    clipRect(left = 0f, top = 0f, right = size.width, bottom = size.height) {
        for (index in 0 until BUFFER_SLOTS) {
            val virtualSlot = index - subSlotPhase
            val left = virtualSlot * slot + (slot - barWidth) / 2f
            val entryExitAlpha = when {
                virtualSlot < EDGE_FADE_SLOTS -> (virtualSlot / EDGE_FADE_SLOTS).coerceIn(0f, 1f)
                virtualSlot > METER_BARS - 1f -> (1f - (virtualSlot - (METER_BARS - 1f))).coerceIn(0f, 1f)
                else -> 1f
            }
            if (entryExitAlpha <= 0.01f) continue
            val entryScale = if (index == BUFFER_SLOTS - 1) (0.4f + 0.6f * subSlotPhase) else 1f
            val normalizedHeight = (displayedHeights[index] * entryScale).coerceIn(MIN_LEVEL, 1f)
            val height = size.height * normalizedHeight
            drawRoundRect(
                color = color.copy(alpha = (0.35f + 0.65f * normalizedHeight) * entryExitAlpha),
                topLeft = Offset(left, (size.height - height) / 2f),
                size = Size(barWidth, height),
                cornerRadius = corner,
            )
        }
    }
}
