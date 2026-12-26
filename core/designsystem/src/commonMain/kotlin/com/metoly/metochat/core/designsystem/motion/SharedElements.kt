@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.motion

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import com.metoly.metochat.core.designsystem.theme.rememberMetoReduceMotion

/**
 * The layout that lets one destination hand an element to the next — the shell owns it, because the
 * shell is the only thing above every destination: a `SharedTransitionLayout` around the nav host.
 *
 * `null` outside one (a preview, a test, a screen drawn on its own): [metoSharedElement] then does
 * nothing and the destinations swap the way they did before.
 */
public val LocalMetoSharedTransition: ProvidableCompositionLocal<SharedTransitionScope?> =
    staticCompositionLocalOf { null }

/**
 * How long a shared element takes to travel between two destinations, in milliseconds (R-MOT-13).
 *
 * One number for both halves of the hand-over: the element's own travel *and* the crossfade the
 * graph plays under it while the two screens change. Matching them is what makes the pair read as
 * one movement — a travel that outlives its screens snaps into place when they are gone, and a fade
 * that outlives the travel shows an empty screen while the photo is still moving.
 */
public const val HERO_TRAVEL_MILLIS: Int = 350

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
 * It is `sharedElement` rather than `sharedBounds` because the two sides show the *same* picture,
 * only bigger — and because only the target's content is drawn inside the moving bounds, the
 * bubble's album and the list cannot clip the photo on its way out of them. A container transform
 * of two different contents would need `sharedBounds` and would have to be drawn in the transition
 * overlay to escape that clip; a hero image does not.
 *
 * [clipShape] clips only the travelling element in the transition overlay. A bubble's parent clip
 * cannot follow it out of the list; on return its own rounded corners must follow its animated
 * bounds instead. At rest the bubble's existing album clip still owns its shape.
 *
 * Nothing happens without [key], without a `SharedTransitionLayout` above the destination, or under
 * reduce motion — there the two screens simply cross over, which is the same information without
 * the journey (R-MOT-8).
 */
@Composable
public fun Modifier.metoSharedElement(key: Any?, clipShape: Shape = RectangleShape): Modifier {
    if (key == null) return this
    val elements = LocalMetoSharedElements.current ?: return this
    if (rememberMetoReduceMotion()) return this
    val overlayClip = remember(elements.transition, clipShape) { elements.transition.OverlayClip(clipShape) }
    return with(elements.transition) {
        sharedElement(
            sharedContentState = rememberSharedContentState(key = key),
            animatedVisibilityScope = elements.visibility,
            // The same length the graph crossfades over ([HERO_TRAVEL_MILLIS]), so the photo lands
            // exactly as the screen under it settles.
            boundsTransform = { _, _ -> tween(HERO_TRAVEL_MILLIS, easing = FastOutSlowInEasing) },
            clipInOverlayDuringTransition = overlayClip,
        )
    }
}
