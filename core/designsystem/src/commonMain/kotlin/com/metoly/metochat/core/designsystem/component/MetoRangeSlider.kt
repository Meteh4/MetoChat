@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.metoly.metochat.core.designsystem.decoration.MetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.glassFill
import com.metoly.metochat.core.designsystem.decoration.isGlassRenderingSupported
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.resources.Res
import com.metoly.metochat.core.designsystem.resources.designsystem_range_end_back
import com.metoly.metochat.core.designsystem.resources.designsystem_range_end_forward
import com.metoly.metochat.core.designsystem.resources.designsystem_range_start_back
import com.metoly.metochat.core.designsystem.resources.designsystem_range_start_forward
import com.metoly.metochat.core.designsystem.resources.designsystem_range_state
import com.metoly.metochat.core.designsystem.theme.MetoBorder
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.stringResource

/**
 * The app's custom range and media-trim selector, in place of Material 3's `RangeSlider`
 * (R-COMP-51, ADR 0026, ADR 0028). Shares the construction of [MetoSlider] and [MetoGlassToggle]:
 * a light drawn behind the component's own liquid glass (`glassFill(litContent = true)`, R-COMP-42,
 * R-COMP-44), with start and end handles that swell into [RangeThumbLens] (R-COMP-45) when held and
 * glide on the motion scheme's spatial spring ([MetoRangeSliderMotion]).
 */
@Composable
public fun MetoRangeSlider(
    value: ClosedFloatingPointRange<Float>,
    onValueChange: (ClosedFloatingPointRange<Float>) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    minSpan: Float = 0f,
    playhead: (() -> Float)? = null,
    onPlayheadChange: ((Float) -> Unit)? = null,
    onValueChangeFinished: (() -> Unit)? = null,
    onActiveThumbChange: ((MetoRangeActiveThumb?) -> Unit)? = null,
    colors: MetoSliderColors = MetoSliderDefaults.colors(),
    trackContent: (@Composable BoxScope.() -> Unit)? = null,
) {
    val startSource = remember { MutableInteractionSource() }
    val endSource = remember { MutableInteractionSource() }
    val playheadSource = remember { MutableInteractionSource() }
    val startFraction = fractionOf(value.start, valueRange)
    val endFraction = fractionOf(value.endInclusive, valueRange).coerceAtLeast(startFraction)
    val rangeSpan = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0f)
    val minSpanFraction = if (rangeSpan > 0f) (minSpan / rangeSpan).coerceIn(0f, 1f) else 0f

    val latestPlayhead = rememberUpdatedState(playhead)
    val motion = rememberMetoRangeSliderMotion(startFraction, endFraction, playhead?.invoke() ?: startFraction)
    val restStart = rememberUpdatedState(startFraction)
    val restEnd = rememberUpdatedState(endFraction)
    val restMinSpan = rememberUpdatedState(minSpanFraction)
    SyncRangeMotionEffect(motion, restStart, restEnd, latestPlayhead)

    val geometry = rememberRangeSliderGeometry(hasTrackContent = trackContent != null)
    val startSwell = rememberPressLensSwell(startSource, active = enabled)
    val endSwell = rememberPressLensSwell(endSource, active = enabled)
    val playheadSwell = rememberPressLensSwell(playheadSource, active = enabled)
    var isStartFocused by remember { mutableStateOf(true) }
    val focusedState = rememberUpdatedState(isStartFocused)
    val callbacks = rememberRangeGestureCallbacks(
        value, valueRange, restStart, restEnd, latestPlayhead, restMinSpan, playhead != null,
        startSource, endSource, playheadSource,
        onValueChange, onPlayheadChange, onActiveThumbChange, onValueChangeFinished,
    )
    val haptics = rememberMetoHaptics()
    val trackBackdrop = rememberMetoBackdropState()
    val coreColor = colors.coreColorFor(enabled)
    val lensColor = if (geometry.hasTrackContent) lerp(coreColor, Color.Black, HANDLE_DARKEN_FRACTION) else coreColor
    val minHeight = if (trackContent != null) MetoSpacing.trimStripHeight else MetoSpacing.touchTarget

    Box(
        modifier = modifier
            .defaultMinSize(minHeight = minHeight)
            .rangeSliderSemantics(enabled, restStart.value, restEnd.value, minSpanFraction, callbacks)
            .metoRangeSliderKeys(enabled, geometry.mirrored, focusedState, { isStartFocused = !isStartFocused }, callbacks)
            .focusable(enabled, startSource)
            .metoRangeSliderGestures(enabled, motion, geometry, callbacks, haptics),
        contentAlignment = Alignment.Center,
    ) {
        RangeSliderTrack(
            motion, geometry, startSwell, endSwell, playheadSwell, playhead != null,
            playheadSource, colors, enabled, trackBackdrop, trackContent,
        )
        RangeThumbLens(motion, startSwell, geometry, isStart = true, startSource, trackBackdrop, lensColor)
        RangeThumbLens(motion, endSwell, geometry, isStart = false, endSource, trackBackdrop, lensColor)
    }
}

@Composable
private fun SyncRangeMotionEffect(
    motion: MetoRangeSliderMotion,
    restStart: State<Float>,
    restEnd: State<Float>,
    latestPlayhead: State<(() -> Float)?>,
) {
    LaunchedEffect(motion) {
        snapshotFlow { restStart.value to restEnd.value }.collect { (s, e) -> motion.settleRangeTo(s, e) }
    }
    LaunchedEffect(motion) {
        snapshotFlow { latestPlayhead.value?.invoke() }.collect { current ->
            if (current != null) motion.settlePlayheadTo(current)
        }
    }
}

@Composable
private fun RangeSliderTrack(
    motion: MetoRangeSliderMotion,
    geometry: RangeSliderGeometry,
    startSwell: State<Float>,
    endSwell: State<Float>,
    playheadSwell: State<Float>,
    hasPlayhead: Boolean,
    playheadSource: InteractionSource,
    colors: MetoSliderColors,
    enabled: Boolean,
    backdrop: MetoBackdropState,
    trackContent: (@Composable BoxScope.() -> Unit)?,
) {
    val lightBackdrop = rememberMetoBackdropState()
    val trackShape: Shape = if (geometry.hasTrackContent) MaterialTheme.shapes.large else CircleShape
    val darkHandleColor = lerp(colors.coreColorFor(enabled), Color.Black, HANDLE_DARKEN_FRACTION)
    val fill = glassFill(
        backdrop = lightBackdrop,
        shape = trackShape as? RoundedCornerShape,
        opaqueColor = if (geometry.hasTrackContent) darkHandleColor else MaterialTheme.colorScheme.surfaceContainerLow,
        containerColor = if (geometry.hasTrackContent) darkHandleColor else MaterialTheme.colorScheme.surface,
        tint = if (geometry.hasTrackContent) darkHandleColor.copy(alpha = HANDLE_GLASS_TINT_ALPHA) else null,
        withRim = false,
        litContent = true,
    )
    val dissolves = isGlassRenderingSupported
    val borderColor = MetoBorder.color
    val heightDp = if (geometry.hasTrackContent) MetoSpacing.trimStripHeight else MetoSpacing.sliderTrackHeight

    Box(modifier = Modifier.fillMaxWidth().height(heightDp).metoBackdropSource(backdrop)) {
        Box(modifier = Modifier.matchParentSize().metoBackdropSource(lightBackdrop).clip(trackShape)) {
            if (trackContent != null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = MetoSpacing.trimHandleWidth)
                        .clip(MaterialTheme.shapes.medium),
                    content = trackContent,
                )
            }
            Box(
                modifier = Modifier.matchParentSize().drawWithCache {
                    val light = rangeSliderLight(motion, geometry, colors, enabled)
                    onDrawBehind {
                        if (geometry.hasTrackContent) drawRangeSliderCutScrim(light)
                        drawRangeSliderBeam(light, startSwell.value, endSwell.value)
                        if (hasPlayhead) drawRangeSliderPlayheadLight(light, motion.playheadFraction, playheadSwell.value)
                    }
                },
            )
        }
        RangeGlassLayer(motion, geometry, colors, enabled, trackShape, fill.modifier)
        if (hasPlayhead) {
            RangePlayheadGlass(motion, playheadSwell, geometry, lightBackdrop, playheadSource)
        }
        Box(
            modifier = Modifier.matchParentSize().drawWithCache {
                val light = rangeSliderLight(motion, geometry, colors, enabled)
                onDrawBehind { drawRangeSliderThumbs(light, startSwell.value, endSwell.value, dissolves) }
            },
        )
        if (!geometry.hasTrackContent) {
            Box(
                modifier = Modifier.matchParentSize().drawWithCache {
                    val borderWidthPx = MetoBorder.width.toPx()
                    onDrawBehind { drawRangeSliderBorder(borderWidthPx, geometry.cornerRadiusPx, borderColor) }
                },
            )
        }
    }
}

@Composable
private fun BoxScope.RangePlayheadGlass(
    motion: MetoRangeSliderMotion,
    swell: State<Float>,
    geometry: RangeSliderGeometry,
    backdrop: MetoBackdropState,
    interactionSource: InteractionSource,
) {
    val fill = glassFill(
        backdrop = backdrop,
        shape = CircleShape,
        opaqueColor = Color.White.copy(alpha = PLAYHEAD_GLASS_OPAQUE_ALPHA),
        containerColor = Color.White.copy(alpha = PLAYHEAD_GLASS_CONTAINER_ALPHA),
        tint = Color.White.copy(alpha = PLAYHEAD_GLASS_TINT_ALPHA),
        interactionSource = interactionSource,
        withRim = false,
        litContent = true,
    )
    Box(
        modifier = Modifier
            .matchParentSize()
            .atRangePlayhead(motion, swell, geometry)
            .clip(CircleShape)
            .then(fill.modifier),
    )
}

private fun Modifier.atRangePlayhead(
    motion: MetoRangeSliderMotion,
    swell: State<Float>,
    geometry: RangeSliderGeometry,
): Modifier = layout { measurable, constraints ->
    val width = constraints.maxWidth
    val height = constraints.maxHeight
    val s = swell.value.coerceIn(0f, 1f)
    val barWidth = lerp(PlayheadRestWidth.toPx(), PlayheadHeldWidth.toPx(), s).roundToInt().coerceAtLeast(1)
    val verticalInset = PlayheadVerticalInset.toPx()
    val barHeight = (height - 2f * verticalInset).roundToInt().coerceAtLeast(1)
    val placeable = measurable.measure(Constraints.fixed(barWidth, barHeight))
    val clamped = motion.playheadFraction.coerceIn(motion.startFraction, motion.endFraction)
    val centerX = geometry.xOf(clamped, width.toFloat())
    layout(width, height) {
        placeable.place(x = (centerX - barWidth / 2f).roundToInt(), y = (height - placeable.height) / 2)
    }
}

@Composable
private fun RangeGlassLayer(
    motion: MetoRangeSliderMotion,
    geometry: RangeSliderGeometry,
    colors: MetoSliderColors,
    enabled: Boolean,
    trackShape: Shape,
    glassModifier: Modifier,
) {
    if (!geometry.hasTrackContent) {
        Box(modifier = Modifier.fillMaxSize().clip(trackShape).then(glassModifier))
        return
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .drawWithCache {
                val light = rangeSliderLight(motion, geometry, colors, enabled)
                val bracket = buildTrimBracketPath(light, RailClipHeight.toPx())
                onDrawWithContent { clipPath(bracket) { this@onDrawWithContent.drawContent() } }
            }
            .then(glassModifier),
    )
}

@Composable
private fun BoxScope.RangeThumbLens(
    motion: MetoRangeSliderMotion,
    swell: State<Float>,
    geometry: RangeSliderGeometry,
    isStart: Boolean,
    interactionSource: InteractionSource,
    backdrop: MetoBackdropState,
    color: Color,
) {
    val composed by remember(swell) { derivedStateOf { swell.value > 0f } }
    if (!composed) return
    Box(
        modifier = Modifier
            .matchParentSize()
            .atRangeThumb(motion, swell, geometry, isStart)
            .then(pressLensGlass(backdrop, interactionSource, color)),
    )
}

private fun Modifier.atRangeThumb(
    motion: MetoRangeSliderMotion,
    swell: State<Float>,
    geometry: RangeSliderGeometry,
    isStart: Boolean,
): Modifier = layout { measurable, constraints ->
    val width = constraints.maxWidth
    val height = constraints.maxHeight
    val s = swell.value.coerceIn(0f, 1f)
    val lensHeight = if (geometry.hasTrackContent) {
        lerp(geometry.trackHeightPx * HANDLE_LENS_START_FRACTION, geometry.trackHeightPx * HANDLE_LENS_END_FRACTION, s)
    } else {
        lerp(geometry.trackHeightPx, geometry.trackHeightPx * LENS_HEIGHT_FRACTION, s)
    }
    val lensWidth = if (geometry.hasTrackContent) {
        lerp(geometry.handleWidthPx, geometry.handleWidthPx * HANDLE_LENS_WIDTH_MULTIPLIER, s).roundToInt()
    } else {
        (lensHeight * THUMB_ASPECT).roundToInt()
    }
    val placeable = measurable.measure(Constraints.fixed(lensWidth, lensHeight.roundToInt()))
    val fraction = if (isStart) motion.startFraction else motion.endFraction
    val centerX = if (isStart) {
        geometry.startHandleCenterX(fraction, width.toFloat())
    } else {
        geometry.endHandleCenterX(fraction, width.toFloat())
    }
    layout(width, height) {
        placeable.place(x = (centerX - lensWidth / 2f).roundToInt(), y = (height - placeable.height) / 2)
    }
}

@Composable
private fun Modifier.rangeSliderSemantics(
    enabled: Boolean,
    startFraction: Float,
    endFraction: Float,
    minSpan: Float,
    callbacks: RangeSliderGestureCallbacks,
): Modifier {
    val stateText = stringResource(
        Res.string.designsystem_range_state,
        (startFraction * PERCENT_SCALE).roundToInt(),
        (endFraction * PERCENT_SCALE).roundToInt(),
    )
    val startBack = stringResource(Res.string.designsystem_range_start_back)
    val startForward = stringResource(Res.string.designsystem_range_start_forward)
    val endBack = stringResource(Res.string.designsystem_range_end_back)
    val endForward = stringResource(Res.string.designsystem_range_end_forward)
    return semantics {
        stateDescription = stateText
        if (!enabled) disabled()
        customActions = if (enabled) {
            listOf(
                CustomAccessibilityAction(startBack) { stepBoundSemantics(true, -SEMANTIC_STEP, minSpan, callbacks) },
                CustomAccessibilityAction(startForward) { stepBoundSemantics(true, SEMANTIC_STEP, minSpan, callbacks) },
                CustomAccessibilityAction(endBack) { stepBoundSemantics(false, -SEMANTIC_STEP, minSpan, callbacks) },
                CustomAccessibilityAction(endForward) { stepBoundSemantics(false, SEMANTIC_STEP, minSpan, callbacks) },
            )
        } else {
            emptyList()
        }
    }
}

private fun CacheDrawScope.rangeSliderLight(
    motion: MetoRangeSliderMotion,
    geometry: RangeSliderGeometry,
    colors: MetoSliderColors,
    enabled: Boolean,
) = RangeSliderLight(motion.startFraction, motion.endFraction, size.width, size.height, geometry, colors, enabled)

private val RailClipHeight = 3.5.dp
private const val HANDLE_GLASS_TINT_ALPHA = 0.65f
private const val PLAYHEAD_GLASS_OPAQUE_ALPHA = 0.8f
private const val PLAYHEAD_GLASS_CONTAINER_ALPHA = 0.45f
private const val PLAYHEAD_GLASS_TINT_ALPHA = 0.35f
private const val HANDLE_LENS_START_FRACTION = 0.72f
private const val HANDLE_LENS_END_FRACTION = 1.04f
private const val HANDLE_LENS_WIDTH_MULTIPLIER = 1.65f
private const val SEMANTIC_STEP = 0.05f
private const val PERCENT_SCALE = 100
