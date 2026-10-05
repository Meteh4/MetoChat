package com.metoly.metochat.core.designsystem.decoration

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Connects a decorative backdrop ([MetoStarBackdrop]) with the glass surfaces drawn above it
 * ([com.metoly.metochat.core.designsystem.component.MetoGlassSurface]).
 *
 * The blur engine is an implementation detail of the design system: callers only create, provide
 * and pass this state around.
 */
@Stable
public class MetoBackdropState internal constructor() {
    internal val hazeState: HazeState = HazeState()
}

@Composable
public fun rememberMetoBackdropState(): MetoBackdropState = remember { MetoBackdropState() }

/**
 * The backdrop glass surfaces should blur. `null` means there is no backdrop and glass surfaces
 * fall back to an opaque container color.
 */
public val LocalMetoBackdropState: ProvidableCompositionLocal<MetoBackdropState?> =
    staticCompositionLocalOf { null }

/**
 * Full-screen brand backdrop: two large, slowly counter-rotating rounded stars that partially
 * bleed off the screen edges. Everything drawn here is captured as the blur source for
 * [state].
 */
@Composable
public fun MetoStarBackdrop(
    state: MetoBackdropState,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val primaryBrush = remember(colors.primary, colors.tertiary) {
        Brush.linearGradient(listOf(colors.primary, colors.tertiary))
    }
    val secondaryBrush = remember(colors.tertiaryContainer, colors.primaryContainer) {
        Brush.linearGradient(listOf(colors.tertiaryContainer, colors.primaryContainer))
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .hazeSource(state.hazeState),
    ) {
        AnimatedRoundedStar(
            brush = primaryBrush,
            modifier = Modifier.bleedingDecoration(
                sizeFraction = 1.4f,
                centerFractionX = 0.1f,
                centerFractionY = 0.12f,
            ),
        )
        AnimatedRoundedStar(
            brush = secondaryBrush,
            clockwise = false,
            modifier = Modifier.bleedingDecoration(
                sizeFraction = 1.1f,
                centerFractionX = 0.95f,
                centerFractionY = 0.82f,
            ),
        )
    }
}

/**
 * Lays out a square decoration whose side is [sizeFraction] of the parent's shorter side and whose
 * center sits at the given fractions of the parent size, so it may extend past the parent bounds.
 * Pure layout math: works on every window size without platform configuration APIs.
 */
private fun Modifier.bleedingDecoration(
    sizeFraction: Float,
    centerFractionX: Float,
    centerFractionY: Float,
): Modifier = layout { measurable, constraints ->
    val width = constraints.maxWidth
    val height = constraints.maxHeight
    val side = (min(width, height) * sizeFraction).roundToInt()
    val placeable = measurable.measure(Constraints.fixed(side, side))
    layout(width, height) {
        placeable.place(
            x = (width * centerFractionX).roundToInt() - side / 2,
            y = (height * centerFractionY).roundToInt() - side / 2,
        )
    }
}
