package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.util.lerp
import com.metoly.metochat.core.designsystem.decoration.GlassKind
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.glassFill
import com.metoly.metochat.core.designsystem.decoration.glassPressScale
import com.metoly.metochat.core.designsystem.resources.Res
import com.metoly.metochat.core.designsystem.resources.designsystem_toggle_off
import com.metoly.metochat.core.designsystem.resources.designsystem_toggle_on
import com.metoly.metochat.core.designsystem.theme.MetoBorder
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import kotlin.math.PI
import kotlin.math.sin
import org.jetbrains.compose.resources.stringResource

/**
 * A state toggle made of the app's glass: a translucent pill track, and inside it a luminous
 * indicator — a hot core with a soft falloff and a coloured outer glow — that travels from end to
 * end when the state changes, while the muted ON / OFF caption cross-fades at the opposite end.
 *
 * Checked, the indicator rests at the **left** end lit amber with ON captioning the right; unchecked
 * it rests at the **right** end lit green with OFF captioning the left — the lit end and its caption
 * face each other across the track, as in the reference this component reproduces. Callers who need
 * the conventional layout can mirror the component; the state model itself is the ordinary one.
 *
 * The track is the tab bar's family of glass (`glassFill`, untinted theme surface, fully blurred, no
 * rim of its own) ringed by the shared [MetoBorder], and the indicator's light sits **behind** that
 * glass and shows through it, clipped to the pill (R-COMP-22): only the opaque fallback, where there
 * is no backdrop to blur, paints the light over its flat fill. One travel fraction drives the whole
 * change — place, core and glow colour, the travel stretch and both captions (R-COMP-25) — on the
 * motion scheme's spatial spring, the same one the navigation lens settles with, so rapid taps
 * retarget one animation instead of fighting several. Mid-travel the indicator stretches along its
 * motion and squashes across it, exactly as the lens does, and at rest its light breathes.
 *
 * @param checked Whether the toggle is on; the parent owns the state.
 * @param onCheckedChange Called with the new state; the toggle never changes its own appearance.
 * @param enabled A disabled toggle does not respond and is drawn at the shared disabled alpha.
 * @param colors The colour set; override only through [MetoGlassToggleDefaults.colors].
 * @param interactionSource Hoist this to observe or drive the press state from outside; a private
 *   one is created when omitted.
 */
@Composable
public fun MetoGlassToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: MetoGlassToggleColors = MetoGlassToggleDefaults.colors(),
    interactionSource: MutableInteractionSource? = null,
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val transition = updateTransition(targetState = checked, label = "metoGlassToggle")
    // One choreography (R-COMP-25): a single travel fraction drives the indicator's place, its
    // colour, its stretch and both captions, so they can never disagree. ON_END is the checked
    // rest, OFF_END the unchecked one.
    val travel by transition.animateFloat(
        transitionSpec = { MaterialTheme.motionScheme.defaultSpatialSpec<Float>() },
        label = "metoGlassToggleTravel",
    ) { if (it) ON_END else OFF_END }
    // The resting light breathes: an ambient loop, not a state change, so it runs on an explicit
    // duration — the documented exception to R-MOT-1 (R-COMP-26).
    val breathTransition = rememberInfiniteTransition(label = "metoGlassToggleBreath")
    val breath by breathTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(BREATH_MILLIS, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "metoGlassToggleBreathValue",
    )
    val pressScale = glassPressScale(source, pressedScale = TOGGLE_PRESSED_SCALE)
    val onLabel = stringResource(Res.string.designsystem_toggle_on)
    val offLabel = stringResource(Res.string.designsystem_toggle_off)
    val fill = glassFill(
        backdrop = LocalMetoBackdropState.current,
        shape = TrackShape as? RoundedCornerShape,
        opaqueColor = MaterialTheme.colorScheme.surfaceContainerLow,
        containerColor = MaterialTheme.colorScheme.surface,
        fullyBlurred = true,
        interactionSource = source,
        // No glass rim: the shared light-grey border below is the track's only outline.
        withRim = false,
    )
    val isOpaque = fill.kind == GlassKind.Opaque
    // The indicator's light, placed by the fill kind: behind glass, over a flat opaque fill.
    val indicatorLight = Modifier.drawBehind {
        drawToggleLight(travel = travel, breath = breath, colors = colors, enabled = enabled)
    }

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = MetoSpacing.touchTarget, minHeight = MetoSpacing.touchTarget)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                interactionSource = source,
                // The glass answers a press itself — it swells and its light lifts; no ripple.
                indication = null,
                onValueChange = onCheckedChange,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(MetoSpacing.glassToggleTrackWidth)
                .height(MetoSpacing.glassToggleTrackHeight)
                .graphicsLayer {
                    // Animated values are read in the layer phase only (R-MOT-4, R-PERF-5).
                    scaleX = pressScale.value
                    scaleY = pressScale.value
                }
                .clip(TrackShape)
                .then(if (isOpaque) Modifier else indicatorLight)
                .then(fill.modifier)
                .then(if (isOpaque) indicatorLight else Modifier)
                .border(width = MetoBorder.width, color = MetoBorder.color, shape = TrackShape),
        ) {
            Text(
                text = onLabel,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(horizontal = MetoSpacing.lg)
                    .graphicsLayer { alpha = toggleOnLabelAlpha(travel) },
                color = colors.labelColorFor(enabled),
                style = MaterialTheme.typography.labelSmall,
            )
            Text(
                text = offLabel,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(horizontal = MetoSpacing.lg)
                    .graphicsLayer { alpha = toggleOffLabelAlpha(travel) },
                color = colors.labelColorFor(enabled),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

/**
 * One frame of the indicator's light: the wide ambient wash, the coloured glow hugging the
 * indicator, and its hot core — all centred on the travelling indicator, all squashed together
 * along the travel while it moves. Drawn behind the glass (or over the opaque fallback), clipped to
 * the track by the caller, so the light never leaves the pill (R-COMP-21).
 */
private fun DrawScope.drawToggleLight(
    travel: Float,
    breath: Float,
    colors: MetoGlassToggleColors,
    enabled: Boolean,
) {
    val travel01 = travel.coerceIn(ON_END, OFF_END)
    val glowColor = colors.glowColorFor(enabled, travel01)
    val coreColor = colors.coreColorFor(enabled, travel01)
    val stretch = travelStretch(travel01)
    val lightCenter = Offset(
        x = lerp(size.height / 2f, size.width - size.height / 2f, travel01),
        y = size.height / 2f,
    )
    // A moving lamp burns brighter: the light lifts with the stretch and settles as it arrives.
    val intensity = (GLOW_IDLE_INTENSITY + GLOW_TRAVEL_LIFT * (stretch / MAX_TRAVEL_STRETCH)) *
        lerp(BREATH_LOW_LIFT, 1f, breath)
    val glowRadius = size.height * GLOW_RADIUS_FRACTION

    scale(
        scaleX = 1f + stretch,
        scaleY = 1f - stretch * TRAVEL_SQUASH,
        pivot = lightCenter,
    ) {
        // 1. The wide, soft wash: the shared ambient falloff at the glow's colour.
        drawOval(
            brush = ambientLightBrush(
                color = glowColor,
                center = lightCenter,
                radius = glowRadius,
                progress = intensity,
            ),
            topLeft = lightCenter - Offset(glowRadius, glowRadius),
            size = Size(glowRadius * 2f, glowRadius * 2f),
        )
        // 2. The coloured outer glow hugging the indicator.
        val haloRadius = glowRadius * HALO_RADIUS_FRACTION
        drawOval(
            brush = Brush.radialGradient(
                0f to glowColor.copy(alpha = HALO_ALPHA * intensity),
                1f to Color.Transparent,
                center = lightCenter,
                radius = haloRadius,
            ),
            topLeft = lightCenter - Offset(haloRadius, haloRadius),
            size = Size(haloRadius * 2f, haloRadius * 2f),
        )
        // 3. The hot core: a bright centre, its own colour at mid, a soft edge melting into the glow.
        val coreRadius = size.height * CORE_RADIUS_FRACTION
        drawOval(
            brush = Brush.radialGradient(
                0f to lerp(coreColor, Color.White, CORE_HOT_FRACTION),
                CORE_BODY_STOP to coreColor,
                1f to coreColor.copy(alpha = 0f),
                center = lightCenter,
                radius = coreRadius,
            ),
            topLeft = lightCenter - Offset(coreRadius, coreRadius),
            size = Size(coreRadius * 2f, coreRadius * 2f),
        )
    }
}

/**
 * How far the indicator stretches along its motion at [travel] of the way between the ends: none at
 * rest, most mid-travel, none again on arrival — the navigation lens' stretch, driven by place
 * instead of velocity so one fraction stays the single source of motion. Pure and clamped.
 */
internal fun travelStretch(travel: Float): Float =
    (sin(PI.toFloat() * travel.coerceIn(0f, 1f)) * MAX_TRAVEL_STRETCH).coerceAtLeast(0f)

/** Opacity of the ON caption at [travel]: fully shown at the checked end, gone at the other. */
internal fun toggleOnLabelAlpha(travel: Float): Float = 1f - travel.coerceIn(0f, 1f)

/** Opacity of the OFF caption at [travel]: the ON caption's mirror. */
internal fun toggleOffLabelAlpha(travel: Float): Float = travel.coerceIn(0f, 1f)

/** The track: a pill, so liquid glass and the light both follow one round shape. */
private val TrackShape = CircleShape

/** Travel ends: 0 is the checked rest (indicator left), 1 the unchecked one (indicator right). */
private const val ON_END = 0f
private const val OFF_END = 1f

/** How far a travelling indicator stretches along its motion, at most — the lens' cap. */
private const val MAX_TRAVEL_STRETCH = 0.12f

/** Share of the stretch taken from the indicator's height — the lens' squash. */
private const val TRAVEL_SQUASH = 0.5f

/** The glass swells a little under the finger, less than a FAB: the track is wide and low. */
private const val TOGGLE_PRESSED_SCALE = 1.04f

/** One breath of the resting light, in and out. */
private const val BREATH_MILLIS = 2_400

/** How far the breath dims the light at its lowest, against 1 at its fullest. */
private const val BREATH_LOW_LIFT = 0.9f

/** Strength of the indicator's wash at rest; travel lifts it by [GLOW_TRAVEL_LIFT] at most. */
private const val GLOW_IDLE_INTENSITY = 0.8f
private const val GLOW_TRAVEL_LIFT = 0.4f

/** Reach of the wide wash, the coloured halo and the core, as fractions of the track height. */
private const val GLOW_RADIUS_FRACTION = 0.95f
private const val HALO_RADIUS_FRACTION = 0.72f
private const val CORE_RADIUS_FRACTION = 0.36f

/** The halo's strength at its centre, and the core's hot centre and solid body stops. */
private const val HALO_ALPHA = 0.55f
private const val CORE_HOT_FRACTION = 0.55f
private const val CORE_BODY_STOP = 0.45f
