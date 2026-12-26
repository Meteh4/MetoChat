package com.metoly.metochat.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import com.metoly.metochat.core.designsystem.motion.HERO_TRAVEL_MILLIS
import kotlin.test.Test
import kotlin.test.assertEquals

class NavTransitionsTest {
    @Test
    fun openingKeepsTheExistingViewerFadeAndFinalFrameChatDrop() {
        val opening = NavTransitions.SharedAxis.hero()

        assertEquals(fadeIn(tween(HERO_TRAVEL_MILLIS)), opening.targetContentEnter)
        assertEquals(
            fadeOut(tween(durationMillis = 1, delayMillis = HERO_TRAVEL_MILLIS - 1)),
            opening.initialContentExit,
        )
    }

    @Test
    fun returningShowsTheChatImmediatelyWhileTheViewerFadesOverTheFullTravel() {
        val returning = NavTransitions.SharedAxis.heroPop()

        assertEquals(EnterTransition.None, returning.targetContentEnter)
        assertEquals(fadeOut(tween(HERO_TRAVEL_MILLIS)), returning.initialContentExit)
        // NavDisplay calculates pop z-order itself and does not use the transform's zIndex.
    }
}
