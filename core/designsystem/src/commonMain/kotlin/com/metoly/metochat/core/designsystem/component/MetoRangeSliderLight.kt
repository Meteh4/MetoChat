package com.metoly.metochat.core.designsystem.component

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp

/**
 * One frame of a [MetoRangeSlider]'s light, handles and playhead, resolved inside `drawWithCache`
 * so brushes and paths are rebuilt only while a handle or playhead moves (R-COMP-31).
 */
@Immutable
internal class RangeSliderLight(
    val startFraction: Float,
    val endFraction: Float,
    val trackWidth: Float,
    val trackHeight: Float,
    val geometry: RangeSliderGeometry,
    colors: MetoSliderColors,
    enabled: Boolean,
) {
    val startEdgeX: Float = geometry.xOf(startFraction, trackWidth)
    val endEdgeX: Float = geometry.xOf(endFraction, trackWidth)
    val leftEdgeX: Float = minOf(startEdgeX, endEdgeX)
    val rightEdgeX: Float = maxOf(startEdgeX, endEdgeX)

    val startCenter: Offset = Offset(geometry.startHandleCenterX(startFraction, trackWidth), trackHeight / 2f)
    val endCenter: Offset = Offset(geometry.endHandleCenterX(endFraction, trackWidth), trackHeight / 2f)
    val leftHandleCenterX: Float = minOf(startCenter.x, endCenter.x)
    val rightHandleCenterX: Float = maxOf(startCenter.x, endCenter.x)

    val coreColor: Color = colors.coreColorFor(enabled)
    val tailColor: Color = colors.tailColorFor(enabled)
    val hotColor: Color = colors.hotColorFor(enabled)
    val thumbColor: Color = colors.thumbColorFor(enabled)
    val thumbSize: Size = thumbSizeFor(trackHeight)

    val beamLeft: Float = if (geometry.hasTrackContent) {
        (leftEdgeX - geometry.handleWidthPx).coerceAtLeast(0f)
    } else {
        leftHandleCenterX
    }
    val beamRight: Float = if (geometry.hasTrackContent) {
        (rightEdgeX + geometry.handleWidthPx).coerceAtMost(trackWidth)
    } else {
        rightHandleCenterX
    }

    val beamBrush: Brush = Brush.horizontalGradient(
        0f to coreColor,
        0.5f to tailColor,
        1f to coreColor,
        startX = beamLeft,
        endX = beamRight.coerceAtLeast(beamLeft + 1f),
    )

    val sourceRadius: Float = trackHeight * SOURCE_RADIUS_FRACTION
    val startSourceBrush: Brush = Brush.radialGradient(
        0f to hotColor,
        1f to hotColor.copy(alpha = 0f),
        center = startCenter,
        radius = sourceRadius,
    )
    val endSourceBrush: Brush = Brush.radialGradient(
        0f to hotColor,
        1f to hotColor.copy(alpha = 0f),
        center = endCenter,
        radius = sourceRadius,
    )
}

/**
 * Builds the hollow rounded-bracket [Path] framing the kept range of a media strip: the outer
 * rounded rectangle covering both handles and the top/bottom rails, minus the inner kept window.
 */
internal fun buildTrimBracketPath(light: RangeSliderLight, railHeightPx: Float): Path {
    val outerCorner = CornerRadius(light.geometry.cornerRadiusPx)
    val innerCorner = CornerRadius((light.geometry.cornerRadiusPx - railHeightPx).coerceAtLeast(2f))
    val outerRect = Rect(
        offset = Offset(light.beamLeft, 0f),
        size = Size((light.beamRight - light.beamLeft).coerceAtLeast(0f), light.trackHeight),
    )
    val innerRect = Rect(
        offset = Offset(light.leftEdgeX, railHeightPx),
        size = Size(
            width = (light.rightEdgeX - light.leftEdgeX).coerceAtLeast(0f),
            height = (light.trackHeight - 2f * railHeightPx).coerceAtLeast(0f),
        ),
    )
    val outer = Path().apply { addOutline(Outline.Rounded(RoundRect(outerRect, outerCorner))) }
    if (innerRect.width <= 0f || innerRect.height <= 0f) return outer
    val inner = Path().apply { addOutline(Outline.Rounded(RoundRect(innerRect, innerCorner))) }
    return Path().apply { op(outer, inner, PathOperation.Difference) }
}

/**
 * Dims the cut regions outside the kept range on a media strip, clipped to the strip's inner
 * frame area, so the kept frames stand out vividly against the excluded ones.
 */
internal fun DrawScope.drawRangeSliderCutScrim(light: RangeSliderLight) {
    val handleWidth = light.geometry.handleWidthPx
    val framesWidth = (light.trackWidth - 2f * handleWidth).coerceAtLeast(0f)
    if (framesWidth <= 0f) return
    val innerCorner = CornerRadius((light.geometry.cornerRadiusPx - handleWidth * INNER_CORNER_INSET).coerceAtLeast(4f))
    val framesRect = Rect(Offset(handleWidth, 0f), Size(framesWidth, light.trackHeight))
    val clip = Path().apply { addOutline(Outline.Rounded(RoundRect(framesRect, innerCorner))) }
    clipPath(clip) {
        val leftCut = (light.leftEdgeX - handleWidth).coerceAtLeast(0f)
        if (leftCut > 0f) {
            drawRect(CutScrimColor, topLeft = Offset(handleWidth, 0f), size = Size(leftCut, light.trackHeight))
        }
        val rightStart = light.rightEdgeX
        val rightCut = (light.trackWidth - handleWidth - rightStart).coerceAtLeast(0f)
        if (rightCut > 0f) {
            drawRect(CutScrimColor, topLeft = Offset(rightStart, 0f), size = Size(rightCut, light.trackHeight))
        }
    }
}

/**
 * Draws the light behind the glass: either the pill beam between the two thumbs (`!hasTrackContent`)
 * or the illuminated bracket and handle sources around the kept media frames (`hasTrackContent`).
 */
internal fun DrawScope.drawRangeSliderBeam(
    light: RangeSliderLight,
    startSwell: Float,
    endSwell: Float,
) {
    val width = (light.beamRight - light.beamLeft).coerceAtLeast(0f)
    if (width <= 0f) return
    if (!light.geometry.hasTrackContent) {
        val topLeft = Offset(light.beamLeft, 0f)
        val beamSize = Size(width, light.trackHeight)
        val corner = CornerRadius(light.trackHeight / 2f)
        drawRoundRect(brush = light.beamBrush, topLeft = topLeft, size = beamSize, cornerRadius = corner)
        drawRoundRect(brush = light.startSourceBrush, topLeft = topLeft, size = beamSize, cornerRadius = corner)
        drawRoundRect(brush = light.endSourceBrush, topLeft = topLeft, size = beamSize, cornerRadius = corner)
        return
    }
    val bracket = buildTrimBracketPath(light, RailHeight.toPx())
    clipPath(bracket) {
        drawRect(brush = light.beamBrush, topLeft = Offset(light.beamLeft, 0f), size = Size(width, light.trackHeight))
        val startLift = lerp(IDLE_SOURCE_ALPHA, HELD_SOURCE_ALPHA, startSwell.coerceIn(0f, 1f))
        val endLift = lerp(IDLE_SOURCE_ALPHA, HELD_SOURCE_ALPHA, endSwell.coerceIn(0f, 1f))
        drawRect(brush = light.startSourceBrush, alpha = startLift)
        drawRect(brush = light.endSourceBrush, alpha = endLift)
    }
}

/**
 * Draws the resting thumbs or handle capsule grips over the glass, dissolving into the liquid-glass
 * press lens as [startSwell] or [endSwell] grows.
 */
internal fun DrawScope.drawRangeSliderThumbs(
    light: RangeSliderLight,
    startSwell: Float,
    endSwell: Float,
    dissolves: Boolean,
) {
    val startAlpha = if (dissolves) (1f - startSwell).coerceIn(0f, 1f) else 1f
    val endAlpha = if (dissolves) (1f - endSwell).coerceIn(0f, 1f) else 1f
    if (!light.geometry.hasTrackContent) {
        drawPillThumb(light.startCenter, light.thumbSize, light.thumbColor, startAlpha)
        drawPillThumb(light.endCenter, light.thumbSize, light.thumbColor, endAlpha)
        return
    }
    val gripSize = Size(GripWidth.toPx(), GripHeight.toPx())
    val gripColor = lerp(Color.White.copy(alpha = GRIP_REST_ALPHA), Color.White, maxOf(startSwell, endSwell))
    drawHandleGrip(light.startCenter, gripSize, gripColor, startAlpha)
    drawHandleGrip(light.endCenter, gripSize, gripColor, endAlpha)
}

private fun DrawScope.drawPillThumb(center: Offset, thumbSize: Size, color: Color, alpha: Float) {
    if (alpha <= 0f) return
    drawRoundRect(
        color = color,
        topLeft = Offset(center.x - thumbSize.width / 2f, center.y - thumbSize.height / 2f),
        size = thumbSize,
        cornerRadius = CornerRadius(thumbSize.height / 2f),
        alpha = alpha,
    )
}

private fun DrawScope.drawHandleGrip(center: Offset, gripSize: Size, color: Color, alpha: Float) {
    if (alpha <= 0f) return
    drawRoundRect(
        color = color,
        topLeft = Offset(center.x - gripSize.width / 2f, center.y - gripSize.height / 2f),
        size = gripSize,
        cornerRadius = CornerRadius(gripSize.width / 2f),
        alpha = alpha,
    )
}

/**
 * Draws the illuminated capsule playhead needle inside the kept window, with a soft radial halo
 * and crisp capsule core that swells when the user scrubs the playhead directly ([playheadSwell]).
 */
internal fun DrawScope.drawRangeSliderPlayhead(
    light: RangeSliderLight,
    playheadFraction: Float,
    playheadSwell: Float,
) {
    val clamped = playheadFraction.coerceIn(light.startFraction, light.endFraction)
    val x = light.geometry.xOf(clamped, light.trackWidth)
    val swellFactor = lerp(1f, PLAYHEAD_SWELL_SCALE, playheadSwell.coerceIn(0f, 1f))
    val width = PlayheadWidth.toPx() * swellFactor
    val overhang = PlayheadOverhang.toPx() * swellFactor
    val height = light.trackHeight + 2f * overhang
    val haloRadius = PlayheadHaloRadius.toPx() * swellFactor
    val center = Offset(x, light.trackHeight / 2f)

    drawCircle(
        brush = Brush.radialGradient(
            0f to light.hotColor.copy(alpha = PLAYHEAD_HALO_ALPHA),
            1f to light.hotColor.copy(alpha = 0f),
            center = center,
            radius = haloRadius,
        ),
        radius = haloRadius,
        center = center,
    )
    drawRoundRect(
        color = PlayheadShadowColor,
        topLeft = Offset(x - width, -overhang),
        size = Size(width * 2f, height),
        cornerRadius = CornerRadius(width),
    )
    drawRoundRect(
        color = Color.White,
        topLeft = Offset(x - width / 2f, -overhang),
        size = Size(width, height),
        cornerRadius = CornerRadius(width / 2f),
    )
}

/**
 * Draws the shared [color] ring of [borderWidthPx] **outside** the range slider's bounds so neither
 * the pill track nor the media frames and handles are narrowed by the border.
 */
internal fun DrawScope.drawRangeSliderBorder(borderWidthPx: Float, cornerRadiusPx: Float, color: Color) {
    if (borderWidthPx <= 0f) return
    drawRoundRect(
        color = color,
        topLeft = outsetBorderTopLeft(borderWidthPx),
        size = outsetBorderSize(size, borderWidthPx),
        cornerRadius = outsetBorderCornerRadius(cornerRadiusPx, borderWidthPx),
        style = Stroke(width = borderWidthPx),
    )
}

private val RailHeight = 3.5.dp
private val GripWidth = 3.5.dp
private val GripHeight = 20.dp
private val PlayheadWidth = 3.5.dp
private val PlayheadOverhang = 3.dp
private val PlayheadHaloRadius = 14.dp
private val CutScrimColor = Color.Black.copy(alpha = 0.58f)
private val PlayheadShadowColor = Color.Black.copy(alpha = 0.38f)
private const val SOURCE_RADIUS_FRACTION = 0.85f
private const val IDLE_SOURCE_ALPHA = 0.65f
private const val HELD_SOURCE_ALPHA = 1f
private const val GRIP_REST_ALPHA = 0.92f
private const val PLAYHEAD_HALO_ALPHA = 0.45f
private const val PLAYHEAD_SWELL_SCALE = 1.35f
private const val INNER_CORNER_INSET = 0.25f
