package com.metoly.metochat.core.designsystem.component

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
 * The indicator of a [MetoGlassToggle] at one travel. It is two things that cross-fade along the
 * travel: a **disc** — a solid, crisp little pill drawn over the glass, so an unchecked toggle shows
 * no glass effect at all — and a **lamp** — a torch held at the track's end and shone along it, drawn
 * behind the glass, so the glass refracts and diffuses it. At the unchecked rest only the disc is
 * there; as the indicator travels the disc brightens, takes the lamp's colour and dissolves while
 * the lamp comes on behind the glass — ahead of the travel ([litAt]), so the change reads as light
 * early — until at the checked rest only the lamp is left: its source sits at the very rim of the
 * pill's end, its beam — a pill of the disc's proportions grown long — reaches along the track and
 * fades into the glow colour towards the middle, and its outer edge *is* the track's edge (the
 * track clips it). This is the same however the indicator got where it is — carried by the settle
 * animation or held by a finger.
 *
 * Everything that follows the travel is resolved once per travel step: where the indicator sits,
 * how long the beam lies, how far its glow leans, how lit it is, and the brushes. The brushes are
 * centred on the origin and drawn translated to [center], so they survive the breath unchanged.
 * The toggle builds one inside each `drawWithCache` and draws it with [drawToggleLamp] (behind the
 * glass) and [drawToggleDisc] (over it).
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

    /** How lit the indicator is: the unlit disc alone at 0, the lamp alone at 1, ahead of the travel between. */
    val lit: Float = litAt(progress)

    /** Whether any light is cast at all; an unlit disc has no lamp to draw and no glow to breathe. */
    val isLit: Boolean get() = lit > 0f

    /** Whether any of the disc is left to draw over the glass. */
    val hasDisc: Boolean get() = lit < 1f

    /** How far the indicator is stretched along its motion: none at rest, more the faster it moves. */
    val stretch: Float = velocityStretch(velocity)

    /** How long the lamp lies along the track: fully at a rest, gathered round mid-travel. */
    private val spread: Float = travelSpread(progress)

    /** Centre of the indicator in track coordinates: the disc's centre, or the lamp's source. */
    val center: Offset = run {
        val fromStart = indicatorCenterFromStart(progress, trackWidth, trackHeight)
        Offset(if (mirrored) trackWidth - fromStart else fromStart, trackHeight / 2f)
    }

    /** How far the lamp's glow is carried towards the middle of the track, from its source. */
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
    val beamRadius: Float = trackHeight * BEAM_RADIUS_FRACTION
    val beamAspect: Float = restingAspect(DISC_ASPECT, BEAM_REST_ASPECT)

    /** The beam: a pill, [beamAspect] times as wide as it is tall, centred on the source. */
    val beamSize: Size = Size(width = 2f * beamRadius * beamAspect, height = 2f * beamRadius)

    /** Which way along the track leads from the source towards the middle: +1 or −1 in x. */
    private val inward: Float = if (trackWidth / 2f - center.x < 0f) -1f else 1f

    /**
     * How far the beam is shaped as a torch's — hot at the rim, fading inwards — rather than lit
     * evenly like the disc: fully at the checked rest, not at all while it travels gathered.
     */
    private val taper: Float = spread * lit

    /** The disc: a pill, [DISC_ASPECT] times as wide as it is tall, as the gathered beam is. */
    val discSize: Size = Size(
        width = 2f * trackHeight * DISC_RADIUS_FRACTION * DISC_ASPECT,
        height = 2f * trackHeight * DISC_RADIUS_FRACTION,
    )

    /**
     * Width over height of a lamp layer: at its travelling shape while the lamp is barely lit or has
     * gathered to travel, lengthening along the track as it comes on and settles into the checked end.
     */
    private fun restingAspect(moving: Float, rest: Float): Float =
        lerp(moving, lerp(moving, rest, lit), spread)

    private val coreColor = colors.coreColorFor(enabled)
    private val glowColor = colors.glowColorFor(enabled)

    /** The disc's colour: the theme's neutral, brightening and taking the lamp's colour as it goes. */
    val discColor: Color = colors.bodyColorFor(enabled, lit)

    /** How much of the disc is left: it dissolves as the lamp comes on. */
    val discAlpha: Float = 1f - lit

    /** The wide, soft wash: the shared ambient falloff in the glow colour, at full strength. */
    val washBrush: Brush = ambientLightBrush(color = glowColor, center = Offset.Zero, radius = washRadius, progress = 1f)

    /** The coloured glow around the beam, fading straight out. */
    val haloBrush: Brush = Brush.radialGradient(
        0f to glowColor,
        1f to glowColor.copy(alpha = 0f),
        center = Offset.Zero,
        radius = haloRadius,
    )

    /**
     * The beam's fill, along the track from the pill's outer end to its inner one: at the checked
     * rest a hot source up to where the track's rim cuts the pill ([BEAM_RIM_STOP]), the solid core
     * colour, then the glow colour as it reaches along the track, melting into the halo; gathered
     * mid-travel, the core colour evenly, as the disc it is dissolving out of ([taper]).
     */
    val beamBrush: Brush = run {
        val hot = lerp(coreColor, lerp(coreColor, Color.White, BEAM_HOT_FRACTION), taper)
        val warm = lerp(coreColor, lerp(coreColor, glowColor, BEAM_WARM_FRACTION), taper)
        val faded = lerp(coreColor, glowColor.copy(alpha = 0f), taper)
        val halfLength = beamSize.width / 2f
        Brush.linearGradient(
            0f to hot,
            BEAM_RIM_STOP to hot,
            BEAM_CORE_STOP to coreColor,
            BEAM_WARM_STOP to warm,
            1f to faded,
            start = Offset(-inward * halfLength, 0f),
            end = Offset(inward * halfLength, 0f),
        )
    }
}

/**
 * One frame of the lamp, behind the glass, from its source outwards: the wash leaning towards the
 * middle of the track and the halo — soft ovals — then the beam, a pill like the disc, all squashed
 * together along the travel while the indicator moves, at the strength the travel has lit it.
 * Nothing is drawn while the lamp is out. The caller clips it to the track, so the light never
 * leaves the track and the track's end cuts the beam's outer half (R-COMP-21).
 *
 * @param breath The resting lamp's breath, 0 at its lowest and 1 at its fullest; it lives in the
 *   glow around the beam.
 */
internal fun DrawScope.drawToggleLamp(light: ToggleLight, breath: Float) {
    if (!light.isLit) return
    val glow = light.glowStrength * lerp(BREATH_LOW_LIFT, 1f, breath)
    translate(left = light.center.x, top = light.center.y) {
        scale(scaleX = 1f + light.stretch, scaleY = 1f - light.stretch * TRAVEL_SQUASH, pivot = Offset.Zero) {
            // 1. The wash, carried towards the middle: the light reaches into the track, not out of it.
            translate(left = light.lean) {
                drawOvalLight(light.washBrush, light.washRadius, light.washAspect, alpha = glow.coerceAtMost(1f))
            }
            // 2. The halo, leaning the same way but staying with the beam.
            translate(left = light.lean * HALO_LEAN_SHARE) {
                val haloAlpha = (HALO_ALPHA * glow).coerceAtMost(1f)
                drawOvalLight(light.haloBrush, light.haloRadius, light.haloAspect, alpha = haloAlpha)
            }
            // 3. The beam itself — the disc's pill, lit and grown long — as far on as the travel has lit it.
            drawRoundRect(
                brush = light.beamBrush,
                topLeft = Offset(-light.beamSize.width / 2f, -light.beamSize.height / 2f),
                size = light.beamSize,
                cornerRadius = CornerRadius(light.beamRadius),
                alpha = light.lit,
            )
        }
    }
}

/**
 * One frame of the disc, over the glass: one flat colour to a crisp edge — a small pill, the track's
 * own shape, lying along it — squashed along the travel like the lamp, at the opacity the travel
 * has left it. Nothing is drawn once the lamp is fully on. The caller clips it to the track
 * (R-COMP-21).
 */
internal fun DrawScope.drawToggleDisc(light: ToggleLight) {
    if (!light.hasDisc) return
    translate(left = light.center.x, top = light.center.y) {
        scale(scaleX = 1f + light.stretch, scaleY = 1f - light.stretch * TRAVEL_SQUASH, pivot = Offset.Zero) {
            drawRoundRect(
                color = light.discColor,
                topLeft = Offset(-light.discSize.width / 2f, -light.discSize.height / 2f),
                size = light.discSize,
                cornerRadius = CornerRadius(light.discSize.height / 2f),
                alpha = light.discAlpha,
            )
        }
    }
}

/** A radial brush pulled into an oval: a glow of [radius] about the origin, [aspect] times as wide as it is tall. */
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
 * How far the lamp lies spread along the track at [travel]: fully at either rest (1), gathered
 * into a round light mid-travel (0) — the beam settles long into an end and lifts off compact.
 * Pure and clamped.
 */
internal fun travelSpread(travel: Float): Float =
    (1f - sin(PI.toFloat() * travel.coerceIn(0f, 1f))).coerceIn(0f, 1f)

/**
 * How lit the indicator is at [travel]: out at the unchecked rest, fully on at the checked one, and
 * ahead of the travel between — a quadratic ease-out, so the disc has become a light by the time it
 * is half way (three quarters lit) rather than hovering as a warm disc until it arrives. The place
 * still follows the travel exactly; only the light runs ahead. Pure and clamped.
 */
internal fun litAt(travel: Float): Float {
    val remaining = 1f - travel.coerceIn(0f, 1f)
    return 1f - remaining * remaining
}

/**
 * Where the indicator's centre sits at [travel], measured from the start end of a track of
 * [trackWidth] by [trackHeight]: the disc's centre, [DISC_REST_CENTER_FRACTION] of the height in from
 * the start when unchecked; the lamp's source, [LAMP_REST_CENTER_FRACTION] of the height in from
 * the end — at the rim — when checked; and on the straight line between.
 */
internal fun indicatorCenterFromStart(travel: Float, trackWidth: Float, trackHeight: Float): Float = lerp(
    trackHeight * DISC_REST_CENTER_FRACTION,
    trackWidth - trackHeight * LAMP_REST_CENTER_FRACTION,
    travel.coerceIn(0f, 1f),
)

/**
 * How far the indicator's centre moves between its two rests on a track of [trackWidth] by
 * [trackHeight]: the distance a finger drags it across the whole travel.
 */
internal fun indicatorTravelRange(trackWidth: Float, trackHeight: Float): Float =
    (trackWidth - trackHeight * (DISC_REST_CENTER_FRACTION + LAMP_REST_CENTER_FRACTION)).coerceAtLeast(0f)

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
 * The resting lamp's source, as a fraction of the track height in from the end: inside the pill's
 * end cap but well past its centre, at the rim, so the beam is shone from the end of the track
 * along it and the pill's edge cuts the beam's outer half.
 */
private const val LAMP_REST_CENTER_FRACTION = 0.3f

/**
 * Share of the distance from the lamp's source to the track's middle that the wash is carried, and
 * the halo's share of that: the light falls towards the middle of the track, and no further.
 */
private const val GLOW_LEAN = 0.4f
private const val HALO_LEAN_SHARE = 0.5f

/** Radii of the wash, the halo, the beam and the disc as fractions of the track height: half heights. */
private const val WASH_RADIUS_FRACTION = 0.6f
private const val HALO_RADIUS_FRACTION = 0.48f
private const val BEAM_RADIUS_FRACTION = 0.36f
internal const val DISC_RADIUS_FRACTION = 0.33f

/**
 * Width over height of the disc, and of the beam while it travels: a short pill lying along the
 * track — the track's own shape in small — that dissolves into a light of its own proportions.
 */
internal const val DISC_ASPECT = 1.45f

/**
 * The margin between the resting disc and the track, as a fraction of the track height: the same
 * above and below the disc as between its end and the start end of the track, so the disc's end
 * cap is concentric with the track's and the margin runs evenly round it, as a switch's thumb's
 * does.
 */
private const val DISC_MARGIN_FRACTION = 0.17f

/** The resting disc's centre, as a fraction of the track height in from the start. */
internal const val DISC_REST_CENTER_FRACTION = DISC_MARGIN_FRACTION + DISC_RADIUS_FRACTION * DISC_ASPECT

/**
 * Width over height of each lamp layer: long when the lit beam rests along the track's end; the
 * disc's oval (the beam), round (the halo) or a little long (the wash) when it has barely come on
 * or has gathered to travel.
 */
private const val BEAM_REST_ASPECT = 2f
private const val HALO_REST_ASPECT = 1.8f
private const val WASH_REST_ASPECT = 1.9f
private const val MOVING_ASPECT = 1f
private const val WASH_MOVING_ASPECT = 1.2f

/** The halo's strength at its centre, and how far the beam's source whitens and its far end warms. */
private const val HALO_ALPHA = 0.55f
private const val BEAM_HOT_FRACTION = 0.35f
private const val BEAM_WARM_FRACTION = 0.5f

/**
 * Stops of the beam's fill, as fractions of the resting pill from its outer end: the track's rim
 * cuts the pill at [BEAM_RIM_STOP] (the source sits [LAMP_REST_CENTER_FRACTION] in from the rim,
 * half the pill's length is its radius times its resting aspect), so the fill is hot up to there,
 * the core colour at [BEAM_CORE_STOP] and warming from [BEAM_WARM_STOP] to the faded inner end.
 * Declared after the constants they are derived from: file-level initialisers run in order.
 */
private const val BEAM_RIM_STOP =
    (BEAM_RADIUS_FRACTION * BEAM_REST_ASPECT - LAMP_REST_CENTER_FRACTION) / (2f * BEAM_RADIUS_FRACTION * BEAM_REST_ASPECT)
private const val BEAM_CORE_STOP = 0.5f
private const val BEAM_WARM_STOP = 0.75f
