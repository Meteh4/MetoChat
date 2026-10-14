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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import com.metoly.metochat.core.designsystem.decoration.glassFill
import com.metoly.metochat.core.designsystem.decoration.glassPressScale
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.resources.Res
import com.metoly.metochat.core.designsystem.resources.designsystem_toggle_off
import com.metoly.metochat.core.designsystem.resources.designsystem_toggle_on
import com.metoly.metochat.core.designsystem.theme.MetoBorder
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import org.jetbrains.compose.resources.stringResource

/**
 * A state toggle made of the app's glass: a pill track of glass with a luminous indicator **behind**
 * it — a long, soft-edged body of light with a coloured glow leaning towards the middle of the
 * track — that travels from end to end when the state changes, while the muted ON / OFF caption
 * cross-fades in at the end the indicator has left.
 *
 * The rest places are the conventional switch's: checked, the indicator rests at the **end** (the
 * right in left-to-right layouts) lit amber, with ON captioning the start; unchecked it rests at the
 * start lit green, with OFF captioning the end. Both mirror in right-to-left layouts.
 *
 * The indicator is what the glass refracts. It is painted first and captured as the backdrop of the
 * track's glass, and the glass — the tab bar's family (`glassFill`, untinted theme surface, no rim
 * of its own) ringed by the shared [MetoBorder] — is drawn over it as a sibling (R-COMP-42), so the
 * light bends along the pill's ends and diffuses through the surface instead of being painted on it
 * or hidden under it. That backdrop is the toggle's own and holds nothing but its light: the track
 * never blurs the page, needs no backdrop from its screen, and looks the same in a list, in a sheet
 * and in a preview. The glass is lit-content glass (`glassFill(litContent = true)`, ADR 0015): a
 * shallow blur that softens the light without taking its body, refraction at the rim only, and no
 * white-point shift, so the light keeps its colour in both themes. The captions are the glass's
 * content, so they stay crisp.
 *
 * One travel fraction drives the whole change — place, core and glow colour, the indicator's spread
 * and stretch, and both captions (R-COMP-25) — on the motion scheme's spatial spring, the same one
 * the navigation lens settles with, so rapid taps retarget one animation instead of fighting
 * several. At rest the indicator lies long along the track's end; on the move it gathers into a
 * rounder light and stretches along its motion as the lens does; at rest its light breathes. The
 * light itself — its geometry and brushes — is [ToggleLight], in `MetoGlassToggleLight.kt`.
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
    // colour, its shape and both captions, so they can never disagree. OFF_END is the unchecked
    // rest, ON_END the checked one.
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
    // The light's own backdrop: it captures the indicator and nothing else, so the glass over it
    // refracts the light wherever the toggle is placed, with or without a backdrop of the screen's.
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
                },
        ) {
            // 1. The indicator's light: drawn first and captured as the glass's backdrop, clipped
            //    to the pill so the light never leaves it (R-COMP-21).
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .metoBackdropSource(lightBackdrop)
                    .clip(TrackShape)
                    .drawWithCache {
                        // The light's place, shape and colours follow the travel, so they are
                        // resolved here and rebuilt only while the indicator travels; the breath
                        // is read in the draw below, so a resting light redraws cached brushes
                        // (R-COMP-26, R-COMP-31).
                        val light = ToggleLight(
                            travel = travel,
                            trackWidth = size.width,
                            trackHeight = size.height,
                            mirrored = layoutDirection == LayoutDirection.Rtl,
                            colors = colors,
                            enabled = enabled,
                        )
                        onDrawBehind { drawToggleLight(light, breath = breath) }
                    },
            )
            // 2. The glass over the light, ringed by the shared border.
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
                    .graphicsLayer { alpha = toggleOnLabelAlpha(travel) },
                color = colors.labelColorFor(enabled),
                style = MaterialTheme.typography.labelSmall,
            )
            Text(
                text = offLabel,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(horizontal = MetoSpacing.lg)
                    .graphicsLayer { alpha = toggleOffLabelAlpha(travel) },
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

/** The track: a pill, so liquid glass and the light both follow one round shape. */
private val TrackShape: RoundedCornerShape = CircleShape

/** Travel ends: 0 is the unchecked rest (indicator at the start), 1 the checked one (at the end). */
private const val OFF_END = 0f
private const val ON_END = 1f

/** The glass swells a little under the finger, less than a FAB: the track is wide and low. */
private const val TOGGLE_PRESSED_SCALE = 1.04f

/** One breath of the resting light, in and out. */
private const val BREATH_MILLIS = 2_400
