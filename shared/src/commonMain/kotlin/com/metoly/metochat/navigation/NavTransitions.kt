@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.navigation

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.ui.unit.IntSize
import com.metoly.metochat.core.designsystem.motion.HERO_TRAVEL_MILLIS

/**
 * Transitions a Navigation 3 graph uses for push and pop (R-NAV-12).
 *
 * Note: `NavDisplay` replaces the `SizeTransform` of every [ContentTransform] with its own
 * `sizeTransform` parameter, so size animation is configured through [sizeTransform].
 */
internal sealed interface NavTransitions {

    fun forward(): ContentTransform

    fun backward(): ContentTransform

    /** Size animation for the `NavDisplay`, or `null` when destinations fill the screen. */
    val sizeTransform: SizeTransform?

    /**
     * The step a [HeroDestination][com.metoly.metochat.core.navigation.HeroDestination] takes: the
     * two screens crossfade where they stand, and the element being handed over (a photo out of its
     * bubble, R-MOT-13) is the only thing that moves.
     *
     * The shared-axis slide of [forward]/[backward] would carry the bubble's own copy of that photo
     * sideways while the same photo is already flying towards the viewer: two pictures, two paths,
     * one gesture. A crossfade leaves the screens still, which is what makes the flight read as a
     * hand-over rather than as one of two competing animations.
     *
     * The screen that is leaving does not fade at all: it has to stay where it is, whole, for as
     * long as the element is over it — the bubble the photo came out of is what the eye follows,
     * and a bubble fading out behind its own photo reads as two of them. The new screen fades in on
     * top of it over exactly the time the element needs to land ([HERO_TRAVEL_MILLIS]).
     *
     * The old screen's fade is therefore a one-frame drop at the very end: it holds its last frame
     * for the whole travel and is gone in the next one, which is the public way to say "keep this
     * on screen until the transition is over" — the platform's own
     * `ExitTransition.KeepUntilTransitionsFinished` is internal.
     */
    fun hero(): ContentTransform =
        fadeIn(tween(HERO_TRAVEL_MILLIS)) togetherWith
            fadeOut(tween(durationMillis = 1, delayMillis = HERO_TRAVEL_MILLIS - 1))

    /** Material "shared axis X"-style transitions for regular full-screen destinations. */
    object SharedAxis : NavTransitions {

        private const val OFFSET_FRACTION = 10

        override val sizeTransform: SizeTransform? = null

        override fun forward(): ContentTransform =
            (slideInHorizontally { width -> width / OFFSET_FRACTION } + fadeIn()) togetherWith
                (slideOutHorizontally { width -> -width / OFFSET_FRACTION } + fadeOut())

        override fun backward(): ContentTransform =
            (slideInHorizontally { width -> -width / OFFSET_FRACTION } + fadeIn()) togetherWith
                (slideOutHorizontally { width -> width / OFFSET_FRACTION } + fadeOut())
    }

    /**
     * In-sheet transitions for a `NavDisplay` hosted inside one persistent glass sheet
     * (WrapChat style): the new content slides in from above while the old one fades out; on pop
     * the old content slides away upwards while the previous one fades in. The sheet height
     * springs to the new content's height. Content is clipped by the sheet's own shape.
     */
    object InSheet : NavTransitions {

        override val sizeTransform: SizeTransform = SizeTransform(clip = false) { _, _ ->
            spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow,
                visibilityThreshold = IntSize.VisibilityThreshold,
            )
        }

        override fun forward(): ContentTransform =
            (slideInVertically() + fadeIn()) togetherWith fadeOut()

        override fun backward(): ContentTransform =
            fadeIn() togetherWith (slideOutVertically() + fadeOut())
    }
}
