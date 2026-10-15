package com.metoly.metochat.core.designsystem.component

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale

/**
 * One frame of a [MetoSlider]'s light and thumb, resolved from the thumb's place on a track
 * [trackWidth] by [trackHeight] px: where the thumb is, how strongly the light is cast, the brushes
 * of the beam and of its source, and the thumb's colour. Built in `drawWithCache`, so the brushes
 * are rebuilt only while the thumb moves (R-COMP-31).
 *
 * The light is the toggle's idea at a slider's length (R-COMP-44): a lamp at the thumb, shining
 * back along the track it has covered. Its **beam** is a pill from the track's start to the thumb,
 * ending in a half-round concentric with the thumb's end cap — so under the glass the light's rim
 * runs round the thumb at the thumb's own margin — in a gradient from the tail colour at the start
 * to the core at the thumb; its **source** is a small hot spot at the thumb's centre, an oval of
 * the thumb's proportions, which the glass softens into a halo around the thumb. Both come on over
 * the first stretch of travel ([beamAlpha]).
 */
@Immutable
internal class SliderLight(
    fraction: Float,
    val trackWidth: Float,
    val trackHeight: Float,
    mirrored: Boolean,
    colors: MetoSliderColors,
    enabled: Boolean,
) {
    /** The thumb's centre, in track coordinates. */
    val center: Offset = Offset(thumbCenterX(fraction, trackWidth, trackHeight, mirrored), trackHeight / 2f)

    /** How strongly the light is cast: none at the start of the range. */
    val alpha: Float = beamAlpha(fraction)

    /** The resting thumb: a small solid pill inside the track, the toggle's unlit disc. */
    val thumbSize: Size = Size(
        width = trackHeight * THUMB_HEIGHT_FRACTION * THUMB_ASPECT,
        height = trackHeight * THUMB_HEIGHT_FRACTION,
    )
    val thumbColor: Color = colors.thumbColorFor(enabled)

    /**
     * The beam's pill: from the track's start edge to half a track height past the centre of the
     * thumb's end cap, so its round end is concentric with the cap and ends at the track's end
     * when the thumb does.
     */
    private val capOffset: Float = (thumbSize.width - thumbSize.height) / 2f
    val beamLeft: Float = if (mirrored) center.x - capOffset - trackHeight / 2f else 0f
    val beamRight: Float = if (mirrored) trackWidth else center.x + capOffset + trackHeight / 2f
    val beamBrush: Brush = Brush.horizontalGradient(
        0f to colors.tailColorFor(enabled),
        1f to colors.coreColorFor(enabled),
        startX = if (mirrored) trackWidth else 0f,
        endX = center.x,
    )

    /** The source: a radial hot spot at the thumb, fading out within [SOURCE_RADIUS_FRACTION] heights. */
    val sourceRadius: Float = trackHeight * SOURCE_RADIUS_FRACTION
    val sourceBrush: Brush = colors.hotColorFor(enabled).let { hot ->
        Brush.radialGradient(0f to hot, 1f to hot.copy(alpha = 0f), center = center, radius = sourceRadius)
    }
}

/** The light behind the glass: the beam along the covered track and its source under the thumb. */
internal fun DrawScope.drawSliderBeam(light: SliderLight) {
    if (light.alpha <= 0f) return
    drawRoundRect(
        brush = light.beamBrush,
        topLeft = Offset(light.beamLeft, 0f),
        size = Size(light.beamRight - light.beamLeft, light.trackHeight),
        cornerRadius = CornerRadius(light.trackHeight / 2f),
        alpha = light.alpha,
    )
    // The hot spot is pulled along the track into the thumb's proportions, as the toggle's beam is.
    scale(scaleX = THUMB_ASPECT, scaleY = 1f, pivot = light.center) {
        drawCircle(brush = light.sourceBrush, radius = light.sourceRadius, center = light.center, alpha = light.alpha)
    }
}

/**
 * The resting thumb over the glass — the glass's content, one flat colour to a crisp edge, a small
 * pill lying along the track — at [alpha]: 1 at rest, dissolving to 0 as the press lens grows out
 * of it and takes its place.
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

/** The source's reach as a share of the track height: a halo just past the thumb, not a glow along the track. */
private const val SOURCE_RADIUS_FRACTION = 0.75f
