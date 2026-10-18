@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke

/**
 * One frame of a [MetoSlider]'s light and thumb, resolved from the thumb's place on a track
 * [trackWidth] by [trackHeight] px with a thumb [thumbHeight] px tall: where the thumb is, how
 * strongly the light is cast, the brushes of the beam and of its source, and the thumb's color.
 * Built in `drawWithCache`, so the brushes are rebuilt only while the thumb moves (R-COMP-31).
 *
 * The light is the toggle's idea at a slider's length (R-COMP-44): a lamp at the thumb, shining
 * back along the track it has covered. Its **beam** is a pill from the track's start to the
 * **middle** of the thumb — its round nose reaches the thumb's center and no further, so the lit
 * track stops exactly where the value is, as a slider's does, and nothing is lit past it. It uses
 * a gradient from the tail color at the start to the core at the thumb, while its **source** is a
 * small radial hot spot at the thumb's center drawn within the beam's own shape, which the glass
 * softens into a glow at the end of the beam. Both come on over the first stretch of travel
 * ([beamAlpha]).
 */
@Immutable
internal class SliderLight(
    fraction: Float,
    val trackWidth: Float,
    val trackHeight: Float,
    thumbHeight: Float,
    mirrored: Boolean,
    colors: MetoSliderColors,
    enabled: Boolean,
) {
    /** The thumb's center, in track coordinates. */
    val center: Offset = Offset(
        x = thumbCenterX(fraction, trackWidth, thumbInset(trackHeight, thumbHeight), mirrored),
        y = trackHeight / 2f,
    )

    /** How strongly the light is cast: none at the start of the range. */
    val alpha: Float = beamAlpha(fraction)

    /** The resting thumb: a solid pill as tall as the track, under its ring — the toggle's unlit disc. */
    val thumbSize: Size = thumbSizeFor(thumbHeight)
    val thumbColor: Color = colors.thumbColorFor(enabled)

    /** The beam's pill: from the track's start edge to the thumb's center, where its nose ends. */
    val beamLeft: Float = if (mirrored) center.x else 0f
    val beamRight: Float = if (mirrored) trackWidth else center.x
    val beamBrush: Brush = Brush.horizontalGradient(
        0f to colors.tailColorFor(enabled),
        1f to colors.coreColorFor(enabled),
        startX = if (mirrored) trackWidth else 0f,
        endX = center.x,
    )

    /** The source: a radial hot spot at the thumb's center, fading out within [SOURCE_RADIUS_FRACTION] heights. */
    val sourceRadius: Float = trackHeight * SOURCE_RADIUS_FRACTION
    val sourceBrush: Brush = colors.hotColorFor(enabled).let { hot ->
        Brush.radialGradient(0f to hot, 1f to hot.copy(alpha = 0f), center = center, radius = sourceRadius)
    }
}

/**
 * The light behind the glass: the beam along the covered track and its source at the beam's end.
 * The source is painted into the beam's own pill, so it brightens the beam's nose under the thumb
 * and lights nothing past the thumb's middle.
 */
internal fun DrawScope.drawSliderBeam(light: SliderLight) {
    if (light.alpha <= 0f) return
    val topLeft = Offset(light.beamLeft, 0f)
    val size = Size(light.beamRight - light.beamLeft, light.trackHeight)
    val corner = CornerRadius(light.trackHeight / 2f)
    drawRoundRect(brush = light.beamBrush, topLeft = topLeft, size = size, cornerRadius = corner, alpha = light.alpha)
    drawRoundRect(brush = light.sourceBrush, topLeft = topLeft, size = size, cornerRadius = corner, alpha = light.alpha)
}

/**
 * The resting thumb over the glass — the glass's content, one flat color to a crisp edge, a pill
 * lying along the track and filling its whole height, edged outside by the shared ring — at [alpha]:
 * 1 at rest, dissolving to 0 as the press lens grows out of it and takes its place.
 */
internal fun DrawScope.drawSliderThumb(light: SliderLight, alpha: Float) {
    if (alpha <= 0f) return
    drawRoundRect(
        color = light.thumbColor,
        topLeft = Offset(light.center.x - light.thumbSize.width / 2f, light.center.y - light.thumbSize.height / 2f),
        size = light.thumbSize,
        cornerRadius = CornerRadius(light.thumbSize.height / 2f),
        alpha = alpha,
    )
}

/**
 * Top-left of an outset stroke of [borderWidthPx] drawn outside the component's `(0, 0)` bounds:
 * shifted outward by half the stroke so the inner edge of the stroke lies at `(0, 0)`.
 */
internal fun outsetBorderTopLeft(borderWidthPx: Float): Offset {
    val half = borderWidthPx.coerceAtLeast(0f) / 2f
    return Offset(-half, -half)
}

/**
 * Size of the centerline rectangle of an outset stroke of [borderWidthPx] around [trackSize]:
 * expanded by the stroke width so the stroke extends from `0` to [borderWidthPx] outside each edge.
 */
internal fun outsetBorderSize(trackSize: Size, borderWidthPx: Float): Size {
    val stroke = borderWidthPx.coerceAtLeast(0f)
    return Size(trackSize.width + stroke, trackSize.height + stroke)
}

/**
 * Corner radius of the centerline of an outset stroke of [borderWidthPx] around a corner of
 * [cornerRadiusPx], keeping the outer ring concentric with the inner corner.
 */
internal fun outsetBorderCornerRadius(cornerRadiusPx: Float, borderWidthPx: Float): CornerRadius =
    CornerRadius(cornerRadiusPx.coerceAtLeast(0f) + borderWidthPx.coerceAtLeast(0f) / 2f)

/**
 * Draws the shared [color] ring of [borderWidthPx] **outside** the track's pill bounds, never
 * inside them, so the track, its light and its thumb keep their full height without being narrowed.
 */
internal fun DrawScope.drawSliderBorder(borderWidthPx: Float, color: Color) {
    if (borderWidthPx <= 0f) return
    drawRoundRect(
        color = color,
        topLeft = outsetBorderTopLeft(borderWidthPx),
        size = outsetBorderSize(size, borderWidthPx),
        cornerRadius = outsetBorderCornerRadius(size.height / 2f, borderWidthPx),
        style = Stroke(width = borderWidthPx),
    )
}

/** The source's reach as a share of the track height: a halo just past the thumb, not a glow along the track. */
private const val SOURCE_RADIUS_FRACTION = 0.75f
