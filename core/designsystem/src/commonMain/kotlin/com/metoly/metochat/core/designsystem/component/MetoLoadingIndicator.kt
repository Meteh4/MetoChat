@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.LocalMetoOverlayBackdropState
import com.metoly.metochat.core.designsystem.decoration.glassFill
import com.metoly.metochat.core.designsystem.theme.MetoBorder
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

/**
 * An indeterminate loading indicator: a circular liquid-glass lens inside which the brand's
 * lobed star shape keeps morphing and turning on its own axis, lit from within.
 *
 * The outer orb blurs the nearest [LocalMetoBackdropState] (or [LocalMetoOverlayBackdropState])
 * with [MetoGlassDefaults.chromeTint] and wears a top-lit specular glass sheen and rim; inside
 * that glass orb, the outline cycles through the brand's lobed star family (`MetoLoadingMorph.kt`)
 * — a circle into eight-, four-, six- and three-lobed forms and back — whipping round with an
 * underdamped spring bounce on every morph step while its inner light breathes.
 *
 * Use it for a short indeterminate wait that owns its area — [MetoLoadingScreen] for one that owns
 * the whole screen. A wait whose progress is known needs a determinate indicator instead.
 *
 * @param size The diameter of the outer liquid-glass lens; the morphing shape moves inside it.
 * @param label An optional line under the glass lens, saying what is loading. Merged into the
 *   indicator's announcement.
 * @param colors The colour set; override only through [MetoLoadingIndicatorDefaults.colors].
 */
@Composable
public fun MetoLoadingIndicator(
    modifier: Modifier = Modifier,
    size: Dp = MetoSpacing.loadingIndicatorSize,
    label: String? = null,
    colors: MetoLoadingIndicatorColors = MetoLoadingIndicatorDefaults.colors(),
) {
    val transition = rememberInfiniteTransition(label = "metoLoadingIndicator")
    // A loading loop is ambient motion, not a state transition, so it runs on explicit durations
    // rather than the motion scheme's specs — the documented exception to R-MOT-1.
    val morph = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(MORPH_CYCLE_MILLIS, easing = LinearEasing), RepeatMode.Restart),
        label = "metoLoadingMorph",
    )
    val breath = transition.animateFloat(
        initialValue = LIGHT_IDLE_INTENSITY,
        targetValue = LIGHT_PRESSED_INTENSITY,
        animationSpec = infiniteRepeatable(tween(BREATH_MILLIS, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "metoLoadingBreath",
    )
    // Reused across frames: a morph costs a redraw, never an allocation.
    val path = remember { Path() }
    val backdrop = LocalMetoOverlayBackdropState.current ?: LocalMetoBackdropState.current
    val fill = glassFill(
        backdrop = backdrop,
        shape = CircleShape,
        opaqueColor = MaterialTheme.colorScheme.surfaceContainerLow,
        tint = MetoGlassDefaults.chromeTint,
        fullyBlurred = true,
        withRim = false,
    )
    val borderColor = MetoBorder.color

    Column(
        modifier = modifier.semantics(mergeDescendants = true) {
            progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
        },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.md),
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .then(fill.modifier)
                .drawWithContent {
                    drawContent()
                    drawGlassLensOverlay(
                        indicatorColor = colors.indicatorColor,
                        borderColor = borderColor,
                        intensity = breath.value,
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(size * INNER_SHAPE_FRACTION)
                    // The turn is the morph's own: one progress drives the shapes and the angle, so a
                    // step can never finish its turn before it finishes its shape (R-COMP-26).
                    .graphicsLayer { rotationZ = morphTurnAt(morph.value) }
                    // One shared drawing call (MetoLoadingMorph.kt): body, light inside the shape,
                    // hairline edge. Animated values are read in the draw phase only (R-COMP-26).
                    .drawBehind {
                        drawMorphShape(
                            path = path,
                            frame = morphFrameAt(morph.value),
                            color = colors.indicatorColor,
                            intensity = breath.value,
                        )
                    },
            )
        }
        if (label != null) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.labelColor,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Ratio of the inner morphing shape to the outer glass lens diameter so lobes stay inside the rim. */
private const val INNER_SHAPE_FRACTION = 0.74f

/** One pass through the whole shape cycle: slow enough to read as calm, not as stuck. */
private const val MORPH_CYCLE_MILLIS = 7_200

/** One breath of the light in, or out. */
private const val BREATH_MILLIS = 2_400
