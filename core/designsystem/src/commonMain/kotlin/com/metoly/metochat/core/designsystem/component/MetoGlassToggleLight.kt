package com.metoly.metochat.core.designsystem.component

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.util.lerp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * The indicator of a [MetoGlassToggle] at one travel: a solid disc at the unchecked rest, a lamp —
 * a long, soft-edged body of light with a glow leaning towards the middle of the track — at the
 * checked one, and the disc warming into the lamp in between, however it got there: carried by the
 * settle animation or held by a finger. Everything that follows the travel is resolved once per
 * travel step: where the indicator sits, how long it lies, how far it leans, how lit it is, and the
 * brushes of its three layers. The brushes are centred on the origin and drawn translated to
 * [center], so they depend on colour and size only and survive the breath unchanged. The toggle
 * builds one inside `drawWithCache` and draws it with [drawToggleLight].
 *
 * @param travel The toggle's travel fraction: 0 at the unchecked rest, 1 at the checked one.
 * @param velocity How fast the indicator is moving, in travel fractions per second; it stretches
 *   along its motion like the navigation lens, whether a spring or a finger moves it.
 * @param mirrored Whether the track reads right to left, so the start end is on the right.
 */
internal class ToggleLight(
    travel: Float,
    velocity: Float,
    trackWidth: Float,
    trackHeight: Float,
    mirrored: Boolean,
    colors: MetoGlassToggleColors,
    enabled: Boolean,
) {
    private val progress = travel.coerceIn(0f, 1f)

    /** How lit the indicator is: the unlit disc at 0, the lamp at full power at 1. */
    val lit: Float = progress

    /** Whether any light is cast at all; an unlit disc has no glow to breathe. */
    val isLit: Boolean get() = lit > 0f

    /** How far the indicator is stretched along its motion: none at rest, more the faster it moves. */
    val stretch: Float = velocityStretch(velocity)

    /** How long the indicator lies along the track: fully at rest, gathered round mid-travel. */
    private val spread: Float = travelSpread(progress)

    /** Centre of the indicator in track coordinates. */
    val center: Offset = run {
        val fromStart = indicatorCenterFromStart(progress, trackWidth, trackHeight)
        Offset(if (mirrored) trackWidth - fromStart else fromStart, trackHeight / 2f)
    }

    /** How far the glow is carried towards the middle of the track, from the indicator's centre. */
    val lean: Float = (trackWidth / 2f - center.x) * GLOW_LEAN

    /**
     * Strength of the glow before the breath: it grows with the light, and a moving lamp burns
     * brighter and settles as it arrives.
     */
    val glowStrength: Float = lit * (GLOW_IDLE_INTENSITY + GLOW_TRAVEL_LIFT * (stretch / MAX_TRAVEL_STRETCH))

    val washRadius: Float = trackHeight * WASH_RADIUS_FRACTION
    val washAspect: Float = restingAspect(WASH_MOVING_ASPECT, WASH_REST_ASPECT)
    val haloRadius: Float = trackHeight * HALO_RADIUS_FRACTION
    val haloAspect: Float = restingAspect(MOVING_ASPECT, HALO_REST_ASPECT)
    val bodyRadius: Float = trackHeight * BODY_RADIUS_FRACTION
    val bodyAspect: Float = restingAspect(MOVING_ASPECT, BODY_REST_ASPECT)

    /**
     * Width over height of a layer: round while the indicator is an unlit disc or has gathered to
     * travel, lengthening along the track as it lights up and settles into the checked end.
     */
    private fun restingAspect(moving: Float, rest: Float): Float =
        lerp(moving, lerp(moving, rest, lit), spread)

    private val glowColor = colors.glowColorFor(enabled)
    private val bodyColor = colors.bodyColorFor(enabled, lit)

    /** The wide, soft wash: the shared ambient falloff in the glow colour, at full strength. */
    val washBrush: Brush = ambientLightBrush(color = glowColor, center = Offset.Zero, radius = washRadius, progress = 1f)

    /** The coloured glow hugging the body, fading straight out. */
    val haloBrush: Brush = Brush.radialGradient(
        0f to glowColor,
        1f to glowColor.copy(alpha = 0f),
        center = Offset.Zero,
        radius = haloRadius,
    )

    /**
     * The body. Unlit, one flat colour to its edge: a solid disc. Lit, a hot centre, a solid core
     * colour, and a short feathered edge melting into the glow. In between, the disc's edge softens
     * and its centre whitens as it warms.
     */
    val bodyBrush: Brush = Brush.radialGradient(
        0f to lerp(bodyColor, Color.White, CORE_HOT_FRACTION * lit),
        CORE_HOT_STOP to bodyColor,
        CORE_BODY_STOP to bodyColor,
        1f to bodyColor.copy(alpha = bodyColor.alpha * (1f - lit)),
        center = Offset.Zero,
        radius = bodyRadius,
    )
}

/**
 * One frame of the indicator, from its centre outwards: the wash leaning towards the middle of the
 * track, the halo, then the body — every layer an oval, squashed together along the travel while
 * the indicator moves; the wash and halo are drawn only while there is light to cast. The caller
 * clips it to the track, so the light never leaves the pill (R-COMP-21).
 *
 * @param breath The resting lamp's breath, 0 at its lowest and 1 at its fullest; it lives in the
 *   glow around the body, which stays at full strength.
 */
internal fun DrawScope.drawToggleLight(light: ToggleLight, breath: Float) {
    val glow = light.glowStrength * lerp(BREATH_LOW_LIFT, 1f, breath)
    translate(left = light.center.x, top = light.center.y) {
        scale(scaleX = 1f + light.stretch, scaleY = 1f - light.stretch * TRAVEL_SQUASH, pivot = Offset.Zero) {
            if (light.isLit) {
                // 1. The wash, carried towards the middle: the light reaches into the track, not out of it.
                translate(left = light.lean) {
                    drawOvalLight(light.washBrush, light.washRadius, light.washAspect, alpha = glow.coerceAtMost(1f))
                }
                // 2. The halo, leaning the same way but staying with the body.
                translate(left = light.lean * HALO_LEAN_SHARE) {
                    val haloAlpha = (HALO_ALPHA * glow).coerceAtMost(1f)
                    drawOvalLight(light.haloBrush, light.haloRadius, light.haloAspect, alpha = haloAlpha)
                }
            }
            // 3. The body itself — the disc, or the lamp — at full strength.
            drawOvalLight(light.bodyBrush, light.bodyRadius, light.bodyAspect, alpha = 1f)
        }
    }
}

/** A radial brush pulled into an oval: a disc of [radius] about the origin, [aspect] times as wide as it is tall. */
private fun DrawScope.drawOvalLight(brush: Brush, radius: Float, aspect: Float, alpha: Float) {
    scale(scaleX = aspect, scaleY = 1f, pivot = Offset.Zero) {
        drawCircle(brush = brush, radius = radius, center = Offset.Zero, alpha = alpha)
    }
}

/**
 * How far the indicator stretches along its motion at [velocity] travel fractions per second —
 * the navigation lens' stretch: nothing at rest, growing with speed up to the lens' cap, the same
 * whether a spring or a finger is moving it. Pure and clamped.
 */
internal fun velocityStretch(velocity: Float): Float =
    (abs(velocity) * STRETCH_PER_TRAVEL_PER_SECOND).coerceIn(0f, MAX_TRAVEL_STRETCH)

/**
 * How far the indicator lies spread along the track at [travel]: fully at either rest (1), gathered
 * into a round light mid-travel (0) — the lamp settles long into an end and lifts off compact.
 * Pure and clamped.
 */
internal fun travelSpread(travel: Float): Float =
    (1f - sin(PI.toFloat() * travel.coerceIn(0f, 1f))).coerceIn(0f, 1f)

/**
 * Where the indicator's centre sits at [travel], measured from the start end of a track of
 * [trackWidth] by [trackHeight]: inset [INDICATOR_REST_CENTER_FRACTION] of the height from the
 * start when unchecked, the same from the end when checked, and on the straight line between.
 */
internal fun indicatorCenterFromStart(travel: Float, trackWidth: Float, trackHeight: Float): Float {
    val restInset = trackHeight * INDICATOR_REST_CENTER_FRACTION
    return lerp(restInset, trackWidth - restInset, travel.coerceIn(0f, 1f))
}

/**
 * How far the indicator's centre moves between its two rests on a track of [trackWidth] by
 * [trackHeight]: the distance a finger drags it across the whole travel.
 */
internal fun indicatorTravelRange(trackWidth: Float, trackHeight: Float): Float =
    (trackWidth - 2f * trackHeight * INDICATOR_REST_CENTER_FRACTION).coerceAtLeast(0f)

/** How far a travelling indicator stretches along its motion, at most — the lens' cap. */
private const val MAX_TRAVEL_STRETCH = 0.12f

/** Stretch per travel fraction per second: the cap is reached at four full travels a second. */
private const val STRETCH_PER_TRAVEL_PER_SECOND = 0.03f

/** Share of the stretch taken from the indicator's height — the lens' squash. */
private const val TRAVEL_SQUASH = 0.5f

/** How far the breath dims the glow at its lowest, against 1 at its fullest. */
private const val BREATH_LOW_LIFT = 0.9f

/** Strength of the lit glow at rest; motion lifts it by [GLOW_TRAVEL_LIFT] at most. */
private const val GLOW_IDLE_INTENSITY = 0.8f
private const val GLOW_TRAVEL_LIFT = 0.4f

/**
 * The resting indicator's centre, as a fraction of the track height in from the end it rests at:
 * a little past the end's own radius, so the long body sits inset from the pill's curve.
 */
private const val INDICATOR_REST_CENTER_FRACTION = 0.6f

/**
 * Share of the distance from the indicator's centre to the track's middle that the wash is carried,
 * and the halo's share of that: the light falls towards the middle of the track, and no further.
 */
private const val GLOW_LEAN = 0.4f
private const val HALO_LEAN_SHARE = 0.5f

/** Radii of the wash, the halo and the body as fractions of the track height: their half heights. */
private const val WASH_RADIUS_FRACTION = 0.55f
private const val HALO_RADIUS_FRACTION = 0.44f
private const val BODY_RADIUS_FRACTION = 0.33f

/**
 * Width over height of each layer: long when the lit indicator rests along the track's end, round
 * (the wash a little long still) when it is an unlit disc or has gathered to travel.
 */
private const val BODY_REST_ASPECT = 1.45f
private const val HALO_REST_ASPECT = 1.4f
private const val WASH_REST_ASPECT = 1.7f
private const val MOVING_ASPECT = 1f
private const val WASH_MOVING_ASPECT = 1.2f

/** The halo's strength at its centre, and the lit body's hot centre, its solid core and its feathered edge. */
private const val HALO_ALPHA = 0.55f
private const val CORE_HOT_FRACTION = 0.35f
private const val CORE_HOT_STOP = 0.3f
private const val CORE_BODY_STOP = 0.78f
