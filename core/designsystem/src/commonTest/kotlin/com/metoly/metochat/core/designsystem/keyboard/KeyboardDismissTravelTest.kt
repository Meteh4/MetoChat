@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.keyboard

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KeyboardDismissTravelTest {

    @Test
    fun `a drag shorter than the travel says nothing`() {
        val travel = KeyboardDismissTravel(travelPx = 30f)

        assertFalse(travel.onScrolled(10f))
        assertFalse(travel.onScrolled(19f))
    }

    @Test
    fun `one gesture is counted across its frames`() {
        // The list reports a few pixels per frame, never the whole drag at once.
        val travel = KeyboardDismissTravel(travelPx = 30f)

        assertFalse(travel.onScrolled(12f))
        assertFalse(travel.onScrolled(12f))
        assertTrue(travel.onScrolled(12f))
    }

    @Test
    fun `it answers once and counts the next gesture from the start`() {
        val travel = KeyboardDismissTravel(travelPx = 30f)

        assertTrue(travel.onScrolled(30f))
        // The keyboard is on its way out: the rest of this drag must not dismiss a second time.
        assertFalse(travel.onScrolled(30f))
        assertFalse(travel.onScrolled(20f))
        assertTrue(travel.onScrolled(10f))
    }

    @Test
    fun `which way the finger went does not matter`() {
        val travel = KeyboardDismissTravel(travelPx = 30f)

        assertFalse(travel.onScrolled(-20f))
        assertTrue(travel.onScrolled(-10f))
    }

    @Test
    fun `a scroll the list could not follow is not a drag`() {
        // Nothing moved: the list was already at its end, so the finger was not reading.
        val travel = KeyboardDismissTravel(travelPx = 0f)

        assertFalse(travel.onScrolled(0f))
    }

    @Test
    fun `a travel of nothing dismisses on the first movement`() {
        val travel = KeyboardDismissTravel(travelPx = 0f)

        assertTrue(travel.onScrolled(1f))
    }

    @Test
    fun `resetting forgets the drag that was counted`() {
        val travel = KeyboardDismissTravel(travelPx = 30f)
        travel.onScrolled(25f)

        travel.reset()

        // A keyboard that was put away and called back starts from an empty count.
        assertFalse(travel.onScrolled(25f))
        assertTrue(travel.onScrolled(5f))
    }
}
