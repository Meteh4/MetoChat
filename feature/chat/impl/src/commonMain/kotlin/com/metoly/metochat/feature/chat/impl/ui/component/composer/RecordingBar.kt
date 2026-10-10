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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
private const val MIN_LEVEL = 0.08f
private const val BLINK_MILLIS = 600

/**
 * Shown inside the message field, in place of the text, while recording: cancel, a blinking dot, the elapsed time
 * and a live input meter. [recording] is read by the timer and the meter only, so the ten
 * updates per second never recompose the rest of the screen.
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
        style = MaterialTheme.typography.bodyLarge,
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

/** The newest levels at the end; drawn in the draw phase only. */
@Composable
private fun LevelMeter(recording: () -> RecordingUi?, modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.primary
    Canvas(modifier = modifier) {
        val levels = recording()?.levels.orEmpty()
        val slot = size.width / METER_BARS
        val barWidth = slot * 0.6f
        val missing = METER_BARS - levels.size
        for (index in 0 until METER_BARS) {
            val level = levels.getOrNull(index - missing) ?: 0f
            val height = size.height * level.coerceIn(MIN_LEVEL, 1f)
            val left = index * slot + (slot - barWidth) / 2
            drawRoundRect(
                color = color,
                topLeft = Offset(left, (size.height - height) / 2),
                size = Size(barWidth, height),
                cornerRadius = CornerRadius(barWidth / 2),
            )
        }
    }
}
