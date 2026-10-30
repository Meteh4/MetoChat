@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.motion

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import com.metoly.metochat.core.designsystem.theme.rememberMetoReduceMotion

/**
 * The layout that lets one destination hand an element to the next — the shell owns it, because the
 * shell is the only thing above every destination: [SharedTransitionLayout] around the nav host.
 *
 * `null` outside one (a preview, a test, a screen drawn on its own): [metoSharedElement] then does
 * nothing and the destinations swap the way they did before.
 */
public val LocalMetoSharedTransition: ProvidableCompositionLocal<SharedTransitionScope?> =
    staticCompositionLocalOf { null }

/**
 * What one destination needs to join a transition: the layout's [transition] scope, and the
 * [visibility] scope of the navigation animation that is moving it.
 *
 * Compose asks for both — the scope says which layout coordinates the movement, and the visibility
 * scope says during which enter/exit animation the two copies of the element are on screen
 * together. The app's screens never see this type; they call [metoSharedElement].
 */
@Immutable
public class MetoSharedElements(
    public val transition: SharedTransitionScope,
    public val visibility: AnimatedVisibilityScope,
)

/** The scopes of the destination being drawn; `null` where shared elements are not available. */
public val LocalMetoSharedElements: ProvidableCompositionLocal<MetoSharedElements?> =
    staticCompositionLocalOf { null }

/**
 * Shares this element with the one on the destination it opens: the *same* [key] on both screens
 * turns the photo the user tapped into the photo they are looking at (P5, R-MOT-13).
 *
 * The bounds morph; the content is each screen's own, so the tile keeps its crop and the viewer
 * keeps the whole picture — a container transform, the one pattern M3 reserves for a hero moment
 * (m3.material.io: card → detail, used sparingly).
 *
 * Nothing happens without [key], without a [SharedTransitionLayout] above the destination, or under
 * reduce motion — there the two screens simply cross over, which is the same information without
 * the journey (R-MOT-8).
 */
@Composable
public fun Modifier.metoSharedElement(key: Any?): Modifier {
    if (key == null) return this
    val elements = LocalMetoSharedElements.current ?: return this
    if (rememberMetoReduceMotion()) return this
    return with(elements.transition) {
        sharedBounds(
            sharedContentState = rememberSharedContentState(key = key),
            animatedVisibilityScope = elements.visibility,
            enter = fadeIn(),
            exit = fadeOut(),
            resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(),
            // The bubble's tile is clipped by its album and the list, so the element that flies is
            // drawn above them: a photo growing out of a bubble must not be cut off at the edge of
            // the shape it is leaving.
            renderInOverlay = true,
        )
    }
}
