@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import co.touchlab.kermit.Logger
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

private val glassLog = Logger.withTag("Glass")

@Composable
public fun rememberMetoBackdropState(): MetoBackdropState {
    val state = remember { MetoBackdropState() }
    // Which state this is, so a device log can match a glass surface to the state it was given:
    // the shell's overlay capture and a screen's own capture are different instances.
    remember(state) { glassLog.d { "Backdrop state ${state.hashCode()} in use" } }
    return state
}

/**
 * Captures everything this element draws as the blur source of [state], so glass surfaces drawn
 * *above* it (siblings later in z-order, such as a floating navigation bar) can blur it.
 */
public fun Modifier.metoBackdropSource(state: MetoBackdropState): Modifier = hazeSource(state.hazeState)

/**
 * The backdrop glass surfaces should blur. `null` means there is no backdrop and glass surfaces
 * fall back to an opaque container color.
 */
public val LocalMetoBackdropState: ProvidableCompositionLocal<MetoBackdropState?> =
    staticCompositionLocalOf { null }

/**
 * The backdrop of overlays shown in their own window, such as menus, popups and modal sheets. It
 * captures the whole screen of the current graph, so an overlay can blur whatever lies under it
 * wherever it is placed. `null` means there is none and overlays use [LocalMetoBackdropState] or
 * an opaque color.
 *
 * It is a backdrop for glass drawn **outside** the captured screen only. Glass drawn *inside* it
 * (a toast or a bar within a screen of the graph) is part of what this source records. Because the
 * blur engine excludes a source that encloses the effect, such glass draws nothing but its
 * content. A layer inside the graph that wants glass over its content owns a backdrop for that
 * content (R-COMP-42): the content first as the source, the glass after it as a sibling.
 */
public val LocalMetoOverlayBackdropState: ProvidableCompositionLocal<MetoBackdropState?> =
    staticCompositionLocalOf { null }

/**
 * Full-screen brand backdrop: one large, slowly spinning [RoundedStarShape] that bleeds off the
 * top-start corner. Everything drawn here is captured as the blur source for [state].
 */
@Composable
public fun MetoStarBackdrop(
    state: MetoBackdropState,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val starBrush = remember(colors.primary) { SolidColor(colors.primary) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .hazeSource(state.hazeState),
    ) {
        AnimatedRoundedStar(
            brush = starBrush,
            modifier = Modifier.bleedingDecoration(),
        )
    }
}

private const val STAR_SIZE_FRACTION = 1.3f
private const val STAR_CENTER_X_FRACTION = 0.12f
private const val STAR_CENTER_Y_FRACTION = 0.14f

/**
 * Lays out a square decoration whose side is [STAR_SIZE_FRACTION] of the parent's shorter side and
 * whose center sits at [STAR_CENTER_X_FRACTION] / [STAR_CENTER_Y_FRACTION] of the parent size, so
 * it may extend past the parent bounds. Pure layout math: works on every window size without
 * platform configuration APIs.
 */
private fun Modifier.bleedingDecoration(): Modifier = layout { measurable, constraints ->
    val width = constraints.maxWidth
    val height = constraints.maxHeight
    val side = (min(width, height) * STAR_SIZE_FRACTION).roundToInt()
    val placeable = measurable.measure(Constraints.fixed(side, side))
    layout(width, height) {
        placeable.place(
            x = (width * STAR_CENTER_X_FRACTION).roundToInt() - side / 2,
            y = (height * STAR_CENTER_Y_FRACTION).roundToInt() - side / 2,
        )
    }
}
