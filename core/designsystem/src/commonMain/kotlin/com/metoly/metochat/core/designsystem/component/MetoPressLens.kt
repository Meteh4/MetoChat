@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import com.metoly.metochat.core.designsystem.decoration.MetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.glassLens
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * The press lens of a small control: the tab bar's selection lens, over a checkbox or a radio
 * button while a finger touches it (R-COMP-45).
 *
 * On touch a disc of clear liquid glass grows out of the control's center, past its ring, to
 * [LENS_PRESSED_SCALE], and stays as long as the finger does. When it lifts, the lens shrinks back
 * into the center and is gone, while the control plays its own press underneath (shrink under the
 * finger, pop on release). A tap that lets go before the lens has grown still gets the whole
 * motion — the lens finishes growing, then shrinks — so the glass is seen on every tap and not only
 * on a hold. The glass is the tab bar's ([glassLens]: the same optics, the same spatial spring),
 * tinted with the control's color at [LENS_TINT_ALPHA] — the tint the tab bar's lens wears at
 * rest — so it has a body over a control that gives it little else to refract.
 *
 * It refracts the control alone, captured as the lens' own [backdrop]: the page is not a source a
 * control may consume, since the control is drawn inside it. It is **laid out** at its current
 * size rather than scaled with a layer: a scaled lens would magnify the control it samples and
 * show it twice, once under the lens and once enlarged inside it. When laid out, the lens copy and
 * the control coincide and only the rim bends it, so the control still shrinks under the finger as
 * the lens grows.
 *
 * One `Animatable` — the swell, 0 at rest and 1 fully grown ([rememberPressLensSwell]) — is the
 * whole choreography (R-COMP-25): a press grows it, a release grows it to the full size and shrinks
 * it, and a canceled touch shrinks it. It is read in the layout phase only (R-COMP-26), and nothing
 * is composed while it is 0 (a `derivedStateOf`), so an idle control composes no glass and demands
 * no captured layer. A control whose lens is not centered on it — the slider's thumb, which travels —
 * shares the swell and the glass ([pressLensGlass]) and lays the lens out where its thumb is.
 *
 * @param interactionSource The control's own source (R-COMP-17): the lens answers the same touch
 *   as the control's shrink and wash.
 * @param backdrop The control's private backdrop, holding the control's drawing and nothing else.
 * @param color The control's lit color; the lens is tinted with it.
 * @param active Whether the control answers presses at all; a display-only control shows no lens.
 */
@Composable
internal fun BoxScope.MetoPressLens(
    interactionSource: InteractionSource,
    backdrop: MetoBackdropState,
    color: Color,
    active: Boolean,
) {
    val swell = rememberPressLensSwell(interactionSource, active)
    val composed by remember(swell) { derivedStateOf { swell.value > 0f } }
    if (!composed) return

    Box(
        modifier = Modifier
            .matchParentSize()
            .swollen(swell)
            .then(pressLensGlass(backdrop, interactionSource, color)),
    )
}

/**
 * The swell of a press lens answering [interactionSource]: 0 at rest, 1 fully grown, on the motion
 * scheme's fast spatial spring. A press grows it, a release grows it all the way and then shrinks
 * it (so a quick tap sees the whole motion), and a canceled touch shrinks it; each touch event
 * retargets the one animation. While not [active] it is 0, and a control disabled under a finger
 * loses its lens at once. Read it in layout or draw lambdas only (R-COMP-26).
 */
@Composable
internal fun rememberPressLensSwell(interactionSource: InteractionSource, active: Boolean): State<Float> {
    val swell = remember { Animatable(0f) }
    // The latest spring, read by the running collection: a theme change must not restart it and
    // cut an animation short.
    val spring by rememberUpdatedState(MaterialTheme.motionScheme.fastSpatialSpec<Float>())
    LaunchedEffect(interactionSource, active) {
        if (!active) {
            swell.snapTo(0f)
            return@LaunchedEffect
        }
        interactionSource.interactions.collect { interaction ->
            // Each touch event retargets the one animation; a new one cuts the sequence before it.
            when (interaction) {
                is PressInteraction.Press -> launch { swell.animateTo(1f, spring) }
                is PressInteraction.Release -> launch {
                    // A tap lets go early: the lens still grows all the way before it shrinks.
                    swell.animateTo(1f, spring)
                    swell.animateTo(0f, spring)
                }
                is PressInteraction.Cancel -> launch { swell.animateTo(0f, spring) }
            }
        }
    }
    return swell.asState()
}

/**
 * The lens' glass: the tab bar's clear lens over [backdrop], answering [interactionSource], tinted
 * with [color] at [LENS_TINT_ALPHA]. Where liquid glass cannot be drawn it is that tinted disc alone.
 */
@Composable
internal fun pressLensGlass(backdrop: MetoBackdropState, interactionSource: InteractionSource, color: Color): Modifier {
    val tint = color.copy(alpha = LENS_TINT_ALPHA)
    return glassLens(backdrop, interactionSource, tint = tint) ?: Modifier.background(tint, CircleShape)
}

/**
 * Lays the content out at the incoming size times the swell's share of [LENS_PRESSED_SCALE],
 * centered on it, so the lens' rim is a real edge at every size of the swell. [swell] is read here,
 * in the layout phase (R-COMP-26); the reported size never changes, so the parent is not measured
 * again. A spring settling on 0 may dip under it for a frame; the size never does.
 */
private fun Modifier.swollen(swell: State<Float>): Modifier = layout { measurable, constraints ->
    val width = constraints.maxWidth
    val height = constraints.maxHeight
    val factor = swell.value.coerceAtLeast(0f) * LENS_PRESSED_SCALE
    val placeable = measurable.measure(
        Constraints.fixed((width * factor).roundToInt(), (height * factor).roundToInt()),
    )
    layout(width, height) {
        placeable.place(x = (width - placeable.width) / 2, y = (height - placeable.height) / 2)
    }
}

/**
 * The lens grows to this size over the control: half as large again as the 24dp disc, so it
 * rises visibly past the control that shrinks under the finger, and stays within the touch target.
 */
private const val LENS_PRESSED_SCALE = 1.5f

/** The lens' tint: the opacity the tab bar's lens has at rest, in the control's color. */
private const val LENS_TINT_ALPHA = 0.15f
