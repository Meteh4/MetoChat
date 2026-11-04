@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.navigation

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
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
     * Opening a [HeroDestination][com.metoly.metochat.core.navigation.HeroDestination]: the chat
     * stays put while the viewer fades in above it and the photo alone travels (R-MOT-13).
     * Keep this direction unchanged; the tapped bubble must remain visible beneath the flight.
     */
    fun hero(): ContentTransform =
        fadeIn(tween(HERO_TRAVEL_MILLIS)) togetherWith
            fadeOut(tween(durationMillis = 1, delayMillis = HERO_TRAVEL_MILLIS - 1))

    /**
     * On return, reveal the chat *behind* the viewer from the first frame. Fading the chat in on
     * top of an opaque viewer (and dropping that viewer in one frame) exposes a fullscreen photo
     * and flashes at the landing. Instead fade the viewer away as the shared photo shrinks; the
     * incoming chat is fully drawn under it, with no second screen movement or final-frame cut.
     * NavDisplay itself puts the popped-to scene below the viewer; it ignores a transform's zIndex.
     */
    fun heroPop(): ContentTransform =
        EnterTransition.None togetherWith fadeOut(tween(HERO_TRAVEL_MILLIS))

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
