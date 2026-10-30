@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.navigation

import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A chat, and whatever else a test needs that is simply placed on top of one. */
private data object Chat : NavKey

private data object OtherChat : NavKey

/** A screen the one under it hands an element over to (the media viewer). */
private data object Photo : HeroDestination

/**
 * Pins **how a step is presented** (R-NAV-12, R-MOT-13). The graph asks the navigator, not the back
 * stack, because by the time a pop is animated the popped key is already gone — and a predictive
 * back gesture asks for the spec before the pop even happens.
 */
class NavigatorTest {

    private fun navigator() = Navigator(NavBackStack<NavKey>(Chat))

    @Test
    fun openingAHeroDestinationMakesTheStepAHero() {
        val navigator = navigator()

        navigator.navigate(Photo)

        assertTrue(navigator.isHeroStep)
    }

    @Test
    fun comingBackFromAHeroDestinationIsStillAHeroStep() {
        val navigator = navigator()
        navigator.navigate(Photo)

        navigator.goBack()

        // The photo flies home: the chat would otherwise slide in under a picture that is already
        // travelling towards its own bubble.
        assertTrue(navigator.isHeroStep)
    }

    @Test
    fun aStepBetweenTwoPlainDestinationsIsNotAHeroStep() {
        val navigator = navigator()

        navigator.navigate(OtherChat)

        assertFalse(navigator.isHeroStep)
    }

    @Test
    fun theNextPlainStepForgetsTheHero() {
        val navigator = navigator()
        navigator.navigate(Photo)
        navigator.goBack()

        navigator.navigate(OtherChat)

        // Otherwise one photo opened once would turn every later screen change into a crossfade.
        assertFalse(navigator.isHeroStep)
    }

    @Test
    fun aRefusedStepLeavesTheLastAnswerAlone() {
        val navigator = navigator()
        navigator.navigate(Photo)

        // Nothing is on top of a one-entry stack to pop, so nothing is presented either.
        navigator.goBack()

        assertTrue(navigator.isHeroStep)
        assertFalse(navigator.goBack())
    }
}
