@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.audio

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.haptics.MetoHaptics
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_audio_seek_backward
import com.metoly.metochat.feature.chat.impl.resources.chat_audio_seek_forward
import com.metoly.metochat.feature.chat.impl.resources.chat_voice_seek_position
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import org.jetbrains.compose.resources.stringResource

private val WaveformHeight = 32.dp
private val BarWidth = 3.dp
private val BarMinHeight = 4.dp
private const val BAR_FILL_RATIO = 0.56f
private const val MAX_LEVEL = 100f
private const val SEEK_STEP = 0.1f
private const val FRONTIER_SWELL_RADIUS_BARS = 2.6f
private const val FRONTIER_COLOR_BLEND_BARS = 1.8f
private const val FRONTIER_IDLE_LIFT = 0.12f
private const val FRONTIER_SCRUB_LIFT = 0.24f
private const val FRONTIER_GLOW_ALPHA = 0.26f
private const val FRONTIER_HOT_WHITE_MIX = 0.22f
private const val PROGRESS_VISIBILITY_THRESHOLD = 1e-4f
private const val PLAYBACK_TWEEN_MILLIS = 32
private const val HAPTIC_BAR_STRIDE = 2

/**
 * Interactive loudness bars of a voice message: filled in [activeColor] up to the playback or scrub
 * frontier and in [inactiveColor] beyond it, with sub-pixel horizontal progress clipping, a raised-cosine
 * wave swell, and a soft radial glow under the frontier.
 */
@Composable
internal fun VoiceWaveform(
    waveform: List<Int>,
    progress: () -> Float,
    activeColor: Color,
    inactiveColor: Color,
    enabled: Boolean,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
    isPlaying: Boolean = false,
    onScrub: ((Float?) -> Unit)? = null,
) {
    val motion = MaterialTheme.motionScheme
    val haptics = rememberMetoHaptics()
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    // Read the playback state here, inside the seek control, not in the surrounding message row.
    val targetProgress = (dragFraction ?: progress()).coerceIn(0f, 1f)
    val animatedProgress by animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = if (isPlaying && dragFraction == null && targetProgress > 0f) {
            tween(durationMillis = PLAYBACK_TWEEN_MILLIS, easing = LinearEasing)
        } else {
            spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow,
                visibilityThreshold = PROGRESS_VISIBILITY_THRESHOLD,
            )
        },
        visibilityThreshold = PROGRESS_VISIBILITY_THRESHOLD,
        label = "voiceWaveformProgress",
    )
    val scrubBoost by animateFloatAsState(
        targetValue = when {
            dragFraction != null -> FRONTIER_SCRUB_LIFT
            isPlaying -> FRONTIER_IDLE_LIFT
            else -> 0f
        },
        animationSpec = motion.fastSpatialSpec(),
        label = "voiceWaveformSwell",
    )

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(WaveformHeight)
            .waveformSemantics(targetProgress, enabled, onSeek)
            .waveformGestures(
                enabled = enabled,
                barCount = waveform.size,
                haptics = haptics,
                onDragFraction = { fraction ->
                    dragFraction = fraction
                    onScrub?.invoke(fraction)
                },
                onSeek = onSeek,
            ),
    ) {
        val displayProgress = (dragFraction ?: animatedProgress).coerceIn(0f, 1f)
        drawWaveformBars(waveform, displayProgress, activeColor, inactiveColor, scrubBoost)
    }
}

@Composable
private fun Modifier.waveformSemantics(
    progress: Float,
    enabled: Boolean,
    onSeek: (Float) -> Unit,
): Modifier {
    val positionDesc = stringResource(Res.string.chat_voice_seek_position)
    val backwardLabel = stringResource(Res.string.chat_audio_seek_backward)
    val forwardLabel = stringResource(Res.string.chat_audio_seek_forward)
    return semantics {
        contentDescription = positionDesc
        progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f)
        if (enabled) {
            setProgress { target ->
                onSeek(target.coerceIn(0f, 1f))
                true
            }
            customActions = listOf(
                CustomAccessibilityAction(backwardLabel) {
                    onSeek((progress - SEEK_STEP).coerceIn(0f, 1f))
                    true
                },
                CustomAccessibilityAction(forwardLabel) {
                    onSeek((progress + SEEK_STEP).coerceIn(0f, 1f))
                    true
                },
            )
        }
    }
}

@Composable
private fun Modifier.waveformGestures(
    enabled: Boolean,
    barCount: Int,
    haptics: MetoHaptics,
    onDragFraction: (Float?) -> Unit,
    onSeek: (Float) -> Unit,
): Modifier {
    if (!enabled) return this
    val currentOnDrag by rememberUpdatedState(onDragFraction)
    val currentOnSeek by rememberUpdatedState(onSeek)
    var lastHapticBar by remember { mutableIntStateOf(-1) }
    return pointerInput(barCount) {
        detectTapGestures { offset ->
            val fraction = waveformFractionAt(offset.x, size.width.toFloat())
            haptics.selectionChanged()
            currentOnDrag(null)
            currentOnSeek(fraction)
        }
    }.pointerInput(barCount) {
        var latestFraction = 0f
        detectHorizontalDragGestures(
            onDragStart = { startOffset ->
                latestFraction = waveformFractionAt(startOffset.x, size.width.toFloat())
                lastHapticBar = waveformBarIndexAt(latestFraction, barCount)
                haptics.selectionChanged()
                currentOnDrag(latestFraction)
                currentOnSeek(latestFraction)
            },
            onHorizontalDrag = { change, _ ->
                change.consume()
                latestFraction = waveformFractionAt(change.position.x, size.width.toFloat())
                val barIndex = waveformBarIndexAt(latestFraction, barCount)
                if (abs(barIndex - lastHapticBar) >= HAPTIC_BAR_STRIDE) {
                    lastHapticBar = barIndex
                    haptics.selectionChanged()
                }
                currentOnDrag(latestFraction)
                currentOnSeek(latestFraction)
            },
            onDragEnd = {
                lastHapticBar = -1
                currentOnDrag(null)
                currentOnSeek(latestFraction)
            },
            onDragCancel = {
                lastHapticBar = -1
                currentOnDrag(null)
            },
        )
    }
}

private fun DrawScope.drawWaveformBars(
    waveform: List<Int>,
    progress: Float,
    activeColor: Color,
    inactiveColor: Color,
    swellBoost: Float,
) {
    val minBarW = BarWidth.toPx()
    val minBarH = BarMinHeight.toPx()
    val count = max(1, (size.width / (minBarW / BAR_FILL_RATIO)).toInt())
    val slotWidth = size.width / count
    val barW = max(minBarW, slotWidth * BAR_FILL_RATIO)
    val radius = CornerRadius(barW / 2f, barW / 2f)
    val frontierX = progress * size.width
    val hotActiveColor = lerp(activeColor, Color.White.copy(alpha = activeColor.alpha), FRONTIER_HOT_WHITE_MIX)

    if (swellBoost > 0f && progress > 0f) {
        val glowCenterX = frontierX.coerceIn(barW, size.width - barW)
        val glowRadius = size.height * 0.85f
        val glowAlpha = FRONTIER_GLOW_ALPHA * (swellBoost / FRONTIER_SCRUB_LIFT).coerceIn(0.45f, 1f)
        drawCircle(
            brush = Brush.radialGradient(
                0f to activeColor.copy(alpha = glowAlpha),
                1f to Color.Transparent,
                center = Offset(glowCenterX, size.height / 2f),
                radius = glowRadius,
            ),
            radius = glowRadius,
            center = Offset(glowCenterX, size.height / 2f),
        )
    }

    for (i in 0 until count) {
        val raw = sampleWaveformSmooth(waveform, i, count)
        val x = i * slotWidth + (slotWidth - barW) / 2f
        val barCenterX = x + barW / 2f
        val distSlots = abs(barCenterX - frontierX) / slotWidth
        val waveBell = if (distSlots < FRONTIER_SWELL_RADIUS_BARS && progress > 0f) {
            0.5f * (1f + cos(PI.toFloat() * (distSlots / FRONTIER_SWELL_RADIUS_BARS)))
        } else {
            0f
        }
        val barH = max(minBarH, (raw + waveBell * swellBoost).coerceIn(0f, 1f) * size.height)
        val topLeft = Offset(x, (size.height - barH) / 2f)
        val barSize = Size(barW, barH)

        val signedSlots = (frontierX - barCenterX) / (slotWidth * FRONTIER_COLOR_BLEND_BARS)
        val smoothCover = smoothStep((signedSlots + 0.5f).coerceIn(0f, 1f))
        val activeTint = lerp(activeColor, hotActiveColor, waveBell * 0.65f)
        val blendedColor = lerp(inactiveColor, activeTint, smoothCover)

        drawRoundRect(color = blendedColor, topLeft = topLeft, size = barSize, cornerRadius = radius)
        if (frontierX > x && frontierX < x + barW) {
            clipRect(left = x, top = topLeft.y, right = frontierX, bottom = topLeft.y + barH) {
                drawRoundRect(color = activeTint, topLeft = topLeft, size = barSize, cornerRadius = radius)
            }
        }
    }
}

internal fun sampleWaveformSmooth(waveform: List<Int>, slotIndex: Int, slotCount: Int): Float {
    if (waveform.isEmpty()) return 0f
    if (waveform.size == 1 || slotCount <= 1) return waveform[0].coerceIn(0, 100) / MAX_LEVEL
    val exactIndex = (slotIndex.toFloat() / (slotCount - 1)) * (waveform.size - 1)
    val leftIndex = floor(exactIndex).toInt().coerceIn(0, waveform.lastIndex)
    val rightIndex = (leftIndex + 1).coerceAtMost(waveform.lastIndex)
    val fraction = exactIndex - leftIndex
    val cosineBlend = 0.5f * (1f - cos(PI.toFloat() * fraction))
    val leftVal = waveform[leftIndex].coerceIn(0, 100) / MAX_LEVEL
    val rightVal = waveform[rightIndex].coerceIn(0, 100) / MAX_LEVEL
    return leftVal + (rightVal - leftVal) * cosineBlend
}

private fun smoothStep(t: Float): Float = t * t * (3f - 2f * t)

internal fun waveformFractionAt(x: Float, width: Float): Float =
    if (width <= 0f) 0f else (x / width).coerceIn(0f, 1f)

internal fun waveformBarIndexAt(fraction: Float, barCount: Int): Int =
    if (barCount <= 1) 0 else (fraction.coerceIn(0f, 1f) * (barCount - 1)).toInt().coerceIn(0, barCount - 1)
