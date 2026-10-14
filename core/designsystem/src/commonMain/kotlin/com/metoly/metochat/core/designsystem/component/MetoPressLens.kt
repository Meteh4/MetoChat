package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import com.metoly.metochat.core.designsystem.decoration.MetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.glassLens
import com.metoly.metochat.core.designsystem.decoration.glassPressScale
import kotlin.math.roundToInt

/**
 * The press lens of a small control: the tab bar's selection lens, over a checkbox or a radio
 * button while a finger holds it (R-COMP-45).
 *
 * On touch a disc of clear liquid glass comes up over the control, swells to [LENS_PRESSED_SCALE]
 * and stays as long as the finger does; when it lifts, the lens shrinks back and clears, while the
 * control plays its own press underneath (shrink under the finger, pop on release). The glass is
 * the tab bar's ([glassLens]: the same optics, the same swell and fade springs), tinted with the
 * control's colour at [LENS_TINT_ALPHA] — the tint the tab bar's lens wears at rest — so it has a
 * body over a control that gives it little else to refract.
 *
 * It refracts the control alone, captured as the lens' own [backdrop]: the page is not a source a
 * control may consume, since the control is drawn inside it. And it is **laid out** at its swollen
 * size rather than scaled with a layer: a scaled lens would magnify the control it samples and
 * show it twice, once under the lens and once enlarged inside it; laid out, the lens copy and the
 * control coincide and only the rim bends it, so the control still shrinks under the finger as the
 * lens grows.
 *
 * Nothing is composed while the lens is clear (a `derivedStateOf` on its fade), so an idle control
 * composes no glass and no captured layer is demanded. The swell is read in the layout phase only;
 * the fade is the one value read in composition, because Haze takes a glass's opacity through its
 * style (as the tab bar's lens does).
 *
 * @param interactionSource The control's own source (R-COMP-17): the lens answers the same touch
 *   as the control's shrink and wash.
 * @param backdrop The control's private backdrop, holding the control's drawing and nothing else.
 * @param color The control's lit colour; the lens is tinted with it.
 * @param active Whether the control answers presses at all; a display-only control shows no lens.
 */
@Composable
internal fun BoxScope.MetoPressLens(
    interactionSource: InteractionSource,
    backdrop: MetoBackdropState,
    color: Color,
    active: Boolean,
) {
    val isPressed by interactionSource.collectIsPressedAsState()
    val swell = glassPressScale(interactionSource, pressedScale = LENS_PRESSED_SCALE)
    val fade = animateFloatAsState(
        targetValue = if (isPressed && active) 1f else 0f,
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "metoPressLensFade",
    )
    val composed by remember { derivedStateOf { fade.value > 0f } }
    if (!composed) return

    val tint = color.copy(alpha = LENS_TINT_ALPHA)
    val glass = glassLens(backdrop, interactionSource, opacity = fade.value, tint = tint)
    Box(
        modifier = Modifier
            .matchParentSize()
            .swollen(swell)
            .then(
                // No liquid glass on this device: the lens is the tab bar's plain tinted disc.
                glass ?: Modifier.graphicsLayer { alpha = fade.value }.background(tint, CircleShape),
            ),
    )
}

/**
 * Lays the content out at the incoming size times [scale], centred on it, so the lens' rim is a
 * real edge at every size of the swell. [scale] is read here, in the layout phase (R-COMP-26); the
 * reported size never changes, so the parent is not measured again.
 */
private fun Modifier.swollen(scale: State<Float>): Modifier = layout { measurable, constraints ->
    val width = constraints.maxWidth
    val height = constraints.maxHeight
    val factor = scale.value
    val placeable = measurable.measure(
        Constraints.fixed((width * factor).roundToInt(), (height * factor).roundToInt()),
    )
    layout(width, height) {
        placeable.place(x = (width - placeable.width) / 2, y = (height - placeable.height) / 2)
    }
}

/**
 * The lens swells to this size over the control: half as large again as the 24dp disc, so it
 * rises visibly past the control that shrinks under the finger, and stays within the touch target.
 */
private const val LENS_PRESSED_SCALE = 1.5f

/** The lens' tint: the opacity the tab bar's lens has at rest, in the control's colour. */
private const val LENS_TINT_ALPHA = 0.15f
