@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

/**
 * MetoChat's circular radio button, the single-choice sibling of [MetoCheckbox] (see
 * `COMPONENT_RULES.md`, R-COMP-*). The two share the ambient light, the press language and
 * the API shape; they differ only in what forms inside the ring.
 *
 * Unselected, it is an empty circle with a 2dp light-gray ring. When [selected], it
 * lights up like the checkbox: the disc fills with solid, lit color inside the ring
 * and casts only a short reflection onto the surface hugging the ring (half a radius
 * out) — the rest of the light never leaves the component. Light, not glass (no blur,
 * no translucency, no specular highlight). A core dot grows into the middle of the lit
 * disc while the light settles; deselecting runs the choreography in reverse.
 *
 * There is deliberately no Material ripple (no default Material 3 indication): the press
 * feedback is the circle itself. Under the finger the disc shrinks and a soft circular wash
 * fills the interior of the ring, while the tab bar's lens grows out of its center. That lens is a
 * disc of clear glass, tinted with the selected color, that rises past the ring and stays as long
 * as the finger holds the button ([MetoPressLens], R-COMP-45). On release the lens shrinks back in
 * (a quick tap still sees it grow all the way first), and an activation that changes the selection
 * springs back with a pop and is felt with `MetoHaptics.selectionChanged` (R-FB-2). Re-tapping
 * the already selected button does nothing perceivable beyond the press, as a radio selection
 * does not change.
 *
 * One animated progress value drives the glow, the ring color and the dot, and it is read
 * only in the draw / layer phases, so animating never recomposes (R-MOT-4, R-PERF-5). The
 * first composition never animates: a radio button that is already selected when it scrolls
 * into view is simply shown selected (R-MOT-3).
 *
 * Pass `null` for [onClick] to render a display-only indicator; the parent then owns the
 * selection semantics (e.g. a whole row declared `selectable` with [Role.RadioButton]),
 * exactly like Material 3's radio button. A non-null [onClick] makes the radio button
 * itself selectable with a [MetoSpacing.touchTarget] touch target around the visual circle.
 * Choosing between the options of one group stays the caller's state; a group of rows
 * should additionally be wrapped in `selectableGroup` by the caller.
 *
 * @param selected Whether this option shows the glow and the core dot.
 * @param onClick Called when the button is tapped, or `null` for a display-only indicator
 *   driven by a parent that owns the click and the semantics.
 * @param enabled Disabled radio buttons do not respond and are drawn muted.
 * @param colors The color set; override only through [MetoRadioButtonDefaults.colors].
 * @param interactionSource Hoist this to observe or drive the press state from outside;
 *   a private one is created when omitted.
 */
@Composable
public fun MetoRadioButton(
    selected: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: MetoRadioButtonColors = MetoRadioButtonDefaults.colors(),
    interactionSource: MutableInteractionSource? = null,
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val motion = MaterialTheme.motionScheme
    val haptics = rememberMetoHaptics()
    val progress by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = motion.fastSpatialSpec(),
        label = "metoRadioButtonProgress",
    )
    val isPressed by source.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed && onClick != null) PRESSED_SCALE else 1f,
        animationSpec = motion.fastSpatialSpec(),
        label = "metoRadioButtonPress",
    )
    // One-shot pop on live false -> true selection (grow past size, then settle), skipping the
    // initial composition frame (R-MOT-3) so parent-driven tiles (`onClick == null`), direct clicks,
    // keyboard, and accessibility activations all share the exact same spring choreography.
    val clickPop = remember { Animatable(1f) }
    val wasSelected = remember { booleanArrayOf(selected) }
    LaunchedEffect(selected) {
        val becameSelected = !wasSelected[0] && selected
        wasSelected[0] = selected
        if (becameSelected) {
            clickPop.animateTo(CLICK_POP_SCALE, motion.fastSpatialSpec())
            clickPop.animateTo(1f, motion.fastSpatialSpec())
        }
    }
    // The circular wash inside the ring while pressed: the custom replacement for a ripple.
    val pressedWash by animateFloatAsState(
        targetValue = if (isPressed && onClick != null) 1f else 0f,
        animationSpec = motion.fastEffectsSpec(),
        label = "metoRadioButtonPressedWash",
    )
    Box(
        modifier = modifier
            .then(if (onClick != null) Modifier.size(MetoSpacing.touchTarget) else Modifier)
            .then(
                if (onClick != null) {
                    Modifier.selectable(
                        selected = selected,
                        enabled = enabled,
                        role = Role.RadioButton,
                        interactionSource = source,
                        // No Material indication: press feedback is circular (see KDoc).
                        indication = null,
                        onClick = {
                            if (!selected) {
                                haptics.selectionChanged()
                            }
                            onClick()
                        },
                    )
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        // The disc's frame, which never scales: the press lens is laid out from it. The disc is
        // drawn inside with its press scale, and captured as the lens' own backdrop (R-COMP-42),
        // so the lens refracts the disc as it is on screen.
        val lensBackdrop = rememberMetoBackdropState()
        Box(modifier = Modifier.size(MetoSpacing.radioButtonSize)) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .metoBackdropSource(lensBackdrop)
                    .graphicsLayer {
                        // Animated values are read in the layer phase only (R-PERF-5): the disc
                        // grows into its glow and answers a press, without recomposing.
                        val settled = progress.coerceIn(0f, 1f)
                        val scale = pressScale * clickPop.value * (UNSELECTED_SCALE + (1f - UNSELECTED_SCALE) * settled)
                        scaleX = scale
                        scaleY = scale
                    }
                    .drawBehind {
                        drawMetoRadioButton(progress = progress, pressedProgress = pressedWash, colors = colors, enabled = enabled)
                    },
            )
            MetoPressLens(
                interactionSource = source,
                backdrop = lensBackdrop,
                color = colors.selectedColorFor(enabled),
                active = onClick != null,
            )
        }
    }
}

/**
 * How far the core dot has grown for a glow [selectedProgress] of 0..1. The glow blooms
 * first and the dot follows it, so the dot only appears once the disc is visibly filled;
 * deselecting reverses the mapping. Pure and clamped, so it can be unit-tested without a
 * composition.
 */
internal fun radioDotProgress(selectedProgress: Float): Float =
    ((selectedProgress - DOT_START) / (1f - DOT_START)).coerceIn(0f, 1f)

/** Draws the short reflection, the lit disc, the ring and the core dot for one frame. */
private fun DrawScope.drawMetoRadioButton(progress: Float, pressedProgress: Float, colors: MetoRadioButtonColors, enabled: Boolean) {
    val settled = progress.coerceIn(0f, 1f)
    val radius = size.minDimension / 2f
    val selectedColor = colors.selectedColorFor(enabled)
    if (settled > 0f) {
        drawLightReflection(color = selectedColor, radius = radius, progress = settled)
        drawLitDisc(color = selectedColor, radius = radius, progress = settled)
    }
    val borderWidth = MetoSpacing.xxs.toPx()
    if (pressedProgress > 0f) {
        // Circular pressed wash, flush with the inside of the ring (never a boxed ripple).
        drawCircle(
            color = selectedColor.copy(alpha = PRESSED_WASH_ALPHA * pressedProgress.coerceIn(0f, 1f)),
            radius = radius - borderWidth,
            center = center,
        )
    }
    // The 2dp ring: its color follows the glow from light gray to the selected color.
    drawCircle(
        color = colors.borderColorFor(enabled = enabled, progress = settled),
        radius = radius - borderWidth / 2f,
        style = Stroke(width = borderWidth),
        center = center,
    )
    drawRadioDot(progress = settled, color = colors.dotColorFor(enabled), radius = radius)
}

/** The core dot: a filled circle growing from the center of the lit disc. */
private fun DrawScope.drawRadioDot(progress: Float, color: Color, radius: Float) {
    val grown = radioDotProgress(progress)
    if (grown <= 0f) return
    drawCircle(
        color = color,
        radius = radius * DOT_RADIUS_FRACTION * grown,
        center = center,
        alpha = grown,
    )
}

/** The glow reaches this fraction of the animation before the core dot starts growing. */
private const val DOT_START = 0.3f

private const val PRESSED_SCALE = 0.84f
private const val CLICK_POP_SCALE = 1.12f
private const val PRESSED_WASH_ALPHA = 0.16f
private const val UNSELECTED_SCALE = 0.94f

/** Radius of the fully grown core dot, as a fraction of the disc radius. */
private const val DOT_RADIUS_FRACTION = 0.42f
