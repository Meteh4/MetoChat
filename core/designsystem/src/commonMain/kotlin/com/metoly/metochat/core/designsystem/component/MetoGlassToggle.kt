@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import com.metoly.metochat.core.designsystem.decoration.glassFill
import com.metoly.metochat.core.designsystem.decoration.glassPressScale
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.theme.MetoBorder
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

/**
 * A state toggle made of the app's glass: a pill track of glass with an indicator that travels from
 * end to end when the state changes. Unchecked, the indicator is a small, solid pill in the theme's
 * neutral sitting **on** the track — a lamp that is out, with no glass effect at all. Checked, it is
 * a lamp **behind** the glass in the theme's primary: a torch held at the track's end and shone
 * along it, its source at the very rim of the pill, its beam fading into the primary's container
 * tone towards the middle, refracted and diffused by the glass over it. Between the two the disc
 * brightens, takes the lamp's colour and dissolves while the lamp comes on behind the glass — ahead
 * of the travel, so the light — and the glass effect with it — grows *as* the indicator travels,
 * not after it arrives. There are no captions: the lamp is the state.
 *
 * The rest places are the conventional switch's: checked, the lamp shines from the **end** (the
 * right in left-to-right layouts); unchecked, the disc rests in the start's end cap. Both mirror in
 * right-to-left layouts.
 *
 * The lamp is what the glass refracts. It is painted first and captured as the backdrop of the
 * track's glass, and the glass — the tab bar's family (`glassFill`, untinted theme surface, no rim
 * of its own) ringed by the shared [MetoBorder] — is drawn over it as a sibling (R-COMP-42), so the
 * light bends along the pill's ends and diffuses through the surface instead of being painted on it
 * or hidden under it. That backdrop is the toggle's own and holds nothing but the lamp: the track
 * never blurs the page, needs no backdrop from its screen, and looks the same in a list, in a sheet
 * and in a preview. The glass is lit-content glass (`glassFill(litContent = true)`, ADR 0015): a
 * shallow blur that softens the light without taking its body, refraction at the rim only, and no
 * white-point shift, so the light keeps its colour in both themes. The disc is the glass's content,
 * drawn over it, so it stays crisp and an unchecked toggle shows no glass at work.
 *
 * A tap toggles; so does a drag. The indicator follows the finger along the track — lighting up or
 * going out with it — and springs onto the end it was let go towards, which becomes the new state
 * ([metoToggleDrag]). Either way **one** travel fraction ([MetoToggleTravel]) drives the whole
 * change — place, how lit the indicator is, the disc's colour and opacity, the beam's spread and
 * stretch (R-COMP-25) — on the motion scheme's spatial spring, the same one the navigation lens
 * settles with, so rapid taps retarget one animation instead of fighting several. On the move the
 * lamp gathers into a rounder light and stretches with its speed as the lens does; at rest a lit
 * one breathes. The indicator itself — its geometry and brushes — is [ToggleLight].
 *
 * @param checked Whether the toggle is on; the parent owns the state.
 * @param onCheckedChange Called with the new state; the toggle never changes its own appearance.
 * @param enabled A disabled toggle does not respond and is drawn at the shared disabled alpha.
 * @param colors The colour set; override only through [MetoGlassToggleDefaults.colors].
 * @param interactionSource Hoist this to observe or drive the press state from outside; a private
 *   one is created when omitted. A drag presses it for as long as it lasts.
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
    // One choreography (R-COMP-25): a single travel fraction drives the indicator's place, how lit
    // it is, the disc's colour and opacity and the beam's shape, so they can never disagree.
    val travel = rememberMetoToggleTravel(checked)
    LaunchedEffect(travel, checked) {
        // The state is the caller's: whenever it changes — after a tap, a drag, or from outside —
        // the indicator springs to its end, from wherever it is and with the velocity it has.
        travel.settleTo(checked.travelEnd())
    }
    // A lit lamp breathes: an ambient loop, not a state change, so it runs on an explicit duration
    // — the documented exception to R-MOT-1 (R-COMP-26). An unchecked toggle never reads it.
    val breathTransition = rememberInfiniteTransition(label = "metoGlassToggleBreath")
    val breath by breathTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(BREATH_MILLIS, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "metoGlassToggleBreathValue",
    )
    val pressScale = glassPressScale(source, pressedScale = TOGGLE_PRESSED_SCALE)
    // The lamp's own backdrop: it captures the lamp and nothing else, so the glass over it refracts
    // the light wherever the toggle is placed, with or without a backdrop of the screen's.
    val lightBackdrop = rememberMetoBackdropState()
    val fill = glassFill(
        backdrop = lightBackdrop,
        shape = TrackShape,
        opaqueColor = MaterialTheme.colorScheme.surfaceContainerLow,
        containerColor = MaterialTheme.colorScheme.surface,
        interactionSource = source,
        // No glass rim: the shared light-grey border below is the track's only outline.
        withRim = false,
        litContent = true,
    )
    val geometry = rememberToggleTrackGeometry()
    val latestChecked = rememberUpdatedState(checked)
    val latestOnCheckedChange = rememberUpdatedState(onCheckedChange)
    val haptics = rememberMetoHaptics()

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
            )
            // After the tap in the chain, so a drag takes the gesture over and cancels the tap.
            .metoToggleDrag(
                travel = travel,
                enabled = enabled,
                checked = latestChecked,
                onCheckedChange = latestOnCheckedChange,
                geometry = geometry,
                interactionSource = source,
                haptics = haptics,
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
                },
        ) {
            // 1. The lamp: drawn first and captured as the glass's backdrop, clipped to the pill so
            //    its light never leaves it and the pill's end cuts its beam (R-COMP-21).
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .metoBackdropSource(lightBackdrop)
                    .clip(TrackShape)
                    .drawWithCache {
                        // The lamp's place, shape, light and colours follow the travel, so they are
                        // resolved here and rebuilt only while it moves; the breath is read in the
                        // draw below, and only by a lit lamp, so a resting lamp redraws cached
                        // brushes and an unchecked toggle redraws nothing (R-COMP-26, R-COMP-31).
                        val light = toggleLight(travel, colors, enabled)
                        onDrawBehind { drawToggleLamp(light, breath = if (light.isLit) breath else 1f) }
                    },
            )
            // 2. The glass over the lamp, ringed by the shared border.
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clip(TrackShape)
                    .then(fill.modifier)
                    .border(width = MetoBorder.width, color = MetoBorder.color, shape = TrackShape),
            )
            // 3. The disc over the glass — the glass's content — dissolving as the lamp comes on.
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clip(TrackShape)
                    .drawWithCache {
                        val light = toggleLight(travel, colors, enabled)
                        onDrawBehind { drawToggleDisc(light) }
                    },
            )
        }
    }
}

/** The [ToggleLight] of this draw cache's track at the travel's current place and speed. */
private fun CacheDrawScope.toggleLight(travel: MetoToggleTravel, colors: MetoGlassToggleColors, enabled: Boolean) =
    ToggleLight(
        travel = travel.value,
        velocity = travel.velocity,
        trackWidth = size.width,
        trackHeight = size.height,
        mirrored = layoutDirection == LayoutDirection.Rtl,
        colors = colors,
        enabled = enabled,
    )

/** The track: a pill, so liquid glass and the indicator both follow one round shape. */
private val TrackShape: RoundedCornerShape = CircleShape

/** The glass swells a little under the finger, less than a FAB: the track is wide and low. */
private const val TOGGLE_PRESSED_SCALE = 1.04f

/** One breath of the resting lamp, in and out. */
private const val BREATH_MILLIS = 2_400
