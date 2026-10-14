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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.metoly.metochat.core.designsystem.resources.Res
import com.metoly.metochat.core.designsystem.resources.designsystem_toggle_off
import com.metoly.metochat.core.designsystem.resources.designsystem_toggle_on
import com.metoly.metochat.core.designsystem.theme.MetoBorder
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import org.jetbrains.compose.resources.stringResource

/**
 * A state toggle made of the app's glass: a pill track of glass with an indicator **behind** it
 * that travels from end to end when the state changes, while the muted ON / OFF caption cross-fades
 * in at the end the indicator has left. Unchecked, the indicator is a solid disc in the theme's
 * neutral — a lamp that is out. Checked, it is lit: a long, soft-edged body of amber light with a
 * glow leaning towards the middle of the track. Between the two it warms from the one into the
 * other, so the light comes on *as* the indicator travels, not after it arrives.
 *
 * The rest places are the conventional switch's: checked, the indicator rests at the **end** (the
 * right in left-to-right layouts) with ON captioning the start; unchecked it rests at the start
 * with OFF captioning the end. Both mirror in right-to-left layouts.
 *
 * The indicator is what the glass refracts. It is painted first and captured as the backdrop of the
 * track's glass, and the glass — the tab bar's family (`glassFill`, untinted theme surface, no rim
 * of its own) ringed by the shared [MetoBorder] — is drawn over it as a sibling (R-COMP-42), so the
 * indicator bends along the pill's ends and its light diffuses through the surface instead of being
 * painted on it or hidden under it. That backdrop is the toggle's own and holds nothing but the
 * indicator: the track never blurs the page, needs no backdrop from its screen, and looks the same
 * in a list, in a sheet and in a preview. The glass is lit-content glass (`glassFill(litContent =
 * true)`, ADR 0015): a shallow blur that softens the light without taking its body, refraction at
 * the rim only, and no white-point shift, so the light keeps its colour in both themes. The
 * captions are the glass's content, so they stay crisp.
 *
 * A tap toggles; so does a drag. The indicator follows the finger along the track — lighting up or
 * going out with it — and springs onto the end it was let go towards, which becomes the new state
 * ([metoToggleDrag]). Either way **one** travel fraction ([MetoToggleTravel]) drives the whole
 * change — place, colour, how lit the indicator is, its spread and stretch, and both captions
 * (R-COMP-25) — on the motion scheme's spatial spring, the same one the navigation lens settles
 * with, so rapid taps retarget one animation instead of fighting several. On the move the indicator
 * gathers into a rounder shape and stretches with its speed as the lens does; at rest a lit one
 * breathes. The indicator itself — its geometry and brushes — is [ToggleLight].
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
    // One choreography (R-COMP-25): a single travel fraction drives the indicator's place, its
    // colour and light, its shape and both captions, so they can never disagree.
    val travel = rememberMetoToggleTravel(checked)
    LaunchedEffect(travel, checked) {
        // The state is the caller's: whenever it changes — after a tap, a drag, or from outside —
        // the indicator springs to its end, from wherever it is and with the velocity it has.
        travel.settleTo(checked.travelEnd())
    }
    // A lit indicator breathes: an ambient loop, not a state change, so it runs on an explicit
    // duration — the documented exception to R-MOT-1 (R-COMP-26). An unlit one never reads it.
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
    // The indicator's own backdrop: it captures the indicator and nothing else, so the glass over
    // it refracts the light wherever the toggle is placed, with or without a backdrop of the screen's.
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
            // 1. The indicator: drawn first and captured as the glass's backdrop, clipped to the
            //    pill so its light never leaves it (R-COMP-21).
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .metoBackdropSource(lightBackdrop)
                    .clip(TrackShape)
                    .drawWithCache {
                        // The indicator's place, shape, light and colours follow the travel, so
                        // they are resolved here and rebuilt only while it moves; the breath is read
                        // in the draw below, and only by a lit indicator, so a resting lamp redraws
                        // cached brushes and a resting disc redraws nothing (R-COMP-26, R-COMP-31).
                        val light = ToggleLight(
                            travel = travel.value,
                            velocity = travel.velocity,
                            trackWidth = size.width,
                            trackHeight = size.height,
                            mirrored = layoutDirection == LayoutDirection.Rtl,
                            colors = colors,
                            enabled = enabled,
                        )
                        onDrawBehind { drawToggleLight(light, breath = if (light.isLit) breath else 1f) }
                    },
            )
            // 2. The glass over the indicator, ringed by the shared border.
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clip(TrackShape)
                    .then(fill.modifier)
                    .border(width = MetoBorder.width, color = MetoBorder.color, shape = TrackShape),
            )
            // 3. The captions, each at the end the indicator leaves: the glass's content.
            Text(
                text = onLabel,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(horizontal = MetoSpacing.lg)
                    .graphicsLayer { alpha = toggleOnLabelAlpha(travel.value) },
                color = colors.labelColorFor(enabled),
                style = MaterialTheme.typography.labelSmall,
            )
            Text(
                text = offLabel,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(horizontal = MetoSpacing.lg)
                    .graphicsLayer { alpha = toggleOffLabelAlpha(travel.value) },
                color = colors.labelColorFor(enabled),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

/** Opacity of the ON caption at [travel]: fully shown at the checked end, gone at the other. */
internal fun toggleOnLabelAlpha(travel: Float): Float = travel.coerceIn(0f, 1f)

/** Opacity of the OFF caption at [travel]: the ON caption's mirror. */
internal fun toggleOffLabelAlpha(travel: Float): Float = 1f - travel.coerceIn(0f, 1f)

/** The track: a pill, so liquid glass and the indicator both follow one round shape. */
private val TrackShape: RoundedCornerShape = CircleShape

/** The glass swells a little under the finger, less than a FAB: the track is wide and low. */
private const val TOGGLE_PRESSED_SCALE = 1.04f

/** One breath of the resting lamp, in and out. */
private const val BREATH_MILLIS = 2_400
