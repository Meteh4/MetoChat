package com.metoly.metochat.core.designsystem.component

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The toggle's motion is one travel fraction — 0 unchecked, 1 checked — so the mappings that read it,
 * and the rule that decides where a drag lands, are pure and clamped and can be reasoned about
 * without rendering anything or moving a pointer (R-COMP-39).
 */
class MetoGlassToggleTest {

    @Test
    fun `the indicator stretches with its speed, up to the lens' cap`() {
        assertEquals(0f, velocityStretch(0f))
        val slow = velocityStretch(1f)
        val fast = velocityStretch(3f)
        assertTrue(slow > 0f, "any motion must stretch a little, was $slow")
        assertTrue(fast > slow, "faster must stretch more: $fast vs $slow")
        assertEquals(0.12f, velocityStretch(4f), absoluteTolerance = 0.000001f)
        assertEquals(0.12f, velocityStretch(40f), absoluteTolerance = 0.000001f)
    }

    @Test
    fun `the stretch is the same in both directions and never negative`() {
        assertEquals(velocityStretch(2f), velocityStretch(-2f), absoluteTolerance = 0.000001f)
        listOf(-50f, -0.1f, 0f, 0.1f, 50f).forEach { velocity ->
            assertTrue(velocityStretch(velocity) in 0f..0.12f, "stretch escaped at velocity $velocity")
        }
    }

    @Test
    fun `the states rest at the two ends of the travel`() {
        assertEquals(0f, false.travelEnd())
        assertEquals(1f, true.travelEnd())
    }

    @Test
    fun `a slow release settles on the nearer rest`() {
        val threshold = 4f
        assertEquals(false, settleTarget(travel = 0.2f, velocity = 0f, flingThreshold = threshold))
        assertEquals(true, settleTarget(travel = 0.8f, velocity = 0f, flingThreshold = threshold))
        // Exactly half way counts as checked: the finger got it there.
        assertEquals(true, settleTarget(travel = 0.5f, velocity = 0f, flingThreshold = threshold))
        // A slow movement the other way does not override the place.
        assertEquals(true, settleTarget(travel = 0.8f, velocity = -1f, flingThreshold = threshold))
        assertEquals(false, settleTarget(travel = 0.2f, velocity = 1f, flingThreshold = threshold))
    }

    @Test
    fun `a flick goes the way it was thrown wherever it lets go`() {
        val threshold = 4f
        assertEquals(true, settleTarget(travel = 0.1f, velocity = 6f, flingThreshold = threshold))
        assertEquals(false, settleTarget(travel = 0.9f, velocity = -6f, flingThreshold = threshold))
        // The threshold itself is a flick.
        assertEquals(true, settleTarget(travel = 0.1f, velocity = threshold, flingThreshold = threshold))
        assertEquals(false, settleTarget(travel = 0.9f, velocity = -threshold, flingThreshold = threshold))
    }

    @Test
    fun `the travel range is the track minus both rest insets`() {
        val width = 76f
        val height = 36f
        val range = indicatorTravelRange(width, height)
        assertEquals(
            indicatorCenterFromStart(1f, width, height) - indicatorCenterFromStart(0f, width, height),
            range,
            absoluteTolerance = 0.0001f,
        )
        assertTrue(range > 0f && range < width)
        // A track too short for its own insets has no travel, never a negative one.
        assertEquals(0f, indicatorTravelRange(10f, 36f))
    }

    @Test
    fun `the indicator lies spread at either rest and gathers round mid-travel`() {
        assertEquals(1f, travelSpread(0f))
        assertEquals(1f, travelSpread(1f), absoluteTolerance = 0.000001f)
        assertEquals(0f, travelSpread(0.5f), absoluteTolerance = 0.000001f)
        // Symmetric, like the stretch it accompanies: leaving and arriving read the same.
        assertEquals(travelSpread(0.2f), travelSpread(0.8f), absoluteTolerance = 0.000001f)
        // Monotonic on the way out: the lamp only gathers as it leaves an end.
        assertTrue(travelSpread(0.1f) > travelSpread(0.3f) && travelSpread(0.3f) > travelSpread(0.5f))
    }

    @Test
    fun `a stray travel value keeps the spread inside its range`() {
        listOf(-3f, -0.25f, 1.25f, 7f).forEach { travel ->
            val spread = travelSpread(travel)
            assertTrue(spread in 0f..1f, "spread escaped at travel $travel: $spread")
            // Outside the track the indicator is at a rest, so it lies fully spread.
            assertEquals(1f, spread, absoluteTolerance = 0.000001f)
        }
    }

    @Test
    fun `the indicator rests inset from the start when unchecked and from the end when checked`() {
        val width = 76f
        val height = 36f
        val unchecked = indicatorCenterFromStart(0f, width, height)
        val checked = indicatorCenterFromStart(1f, width, height)
        // Conventional switch: unchecked at the start, checked at the end.
        assertTrue(unchecked < width / 2f, "unchecked must rest in the start half, was $unchecked")
        assertTrue(checked > width / 2f, "checked must rest in the end half, was $checked")
        // Inset past the end's own radius, so the long body sits inside the pill's curve.
        assertTrue(unchecked > height / 2f, "the rest must clear the end's radius, was $unchecked")
        // Both rests are the same distance in from their own end.
        assertEquals(unchecked, width - checked, absoluteTolerance = 0.0001f)
        // Mid-travel is the middle of the track.
        assertEquals(width / 2f, indicatorCenterFromStart(0.5f, width, height), absoluteTolerance = 0.0001f)
    }

    @Test
    fun `a stray travel value cannot carry the indicator past its rests`() {
        val width = 76f
        val height = 36f
        assertEquals(indicatorCenterFromStart(0f, width, height), indicatorCenterFromStart(-2f, width, height))
        assertEquals(indicatorCenterFromStart(1f, width, height), indicatorCenterFromStart(5f, width, height))
    }

    @Test
    fun `the captions cross-fade exactly once across the travel`() {
        assertEquals(0f, toggleOnLabelAlpha(0f))
        assertEquals(1f, toggleOffLabelAlpha(0f))
        assertEquals(1f, toggleOnLabelAlpha(1f))
        assertEquals(0f, toggleOffLabelAlpha(1f))
        assertEquals(toggleOnLabelAlpha(0.5f), toggleOffLabelAlpha(0.5f), absoluteTolerance = 0.000001f)
        // One caption fades out as the other fades in: together they always sum to one.
        listOf(0.1f, 0.33f, 0.66f, 0.9f).forEach { travel ->
            assertEquals(1f, toggleOnLabelAlpha(travel) + toggleOffLabelAlpha(travel), absoluteTolerance = 0.000001f)
        }
    }

    @Test
    fun `the captions hold at their ends for travel values outside the track`() {
        assertEquals(0f, toggleOnLabelAlpha(-2f))
        assertEquals(1f, toggleOffLabelAlpha(-2f))
        assertEquals(1f, toggleOnLabelAlpha(3f))
        assertEquals(0f, toggleOffLabelAlpha(3f))
    }

    @Test
    fun `each caption owns the rest where the indicator is absent`() {
        // Checked is travel 1: the indicator rests at the end, so the ON caption at the start is lit.
        assertTrue(toggleOnLabelAlpha(1f) > toggleOffLabelAlpha(1f))
        // Unchecked is travel 0: the indicator rests at the start, so the OFF caption at the end is lit.
        assertTrue(toggleOffLabelAlpha(0f) > toggleOnLabelAlpha(0f))
        // And neither caption ever goes translucent-negative or past full.
        (0..100).forEach { step ->
            val travel = step / 100f
            assertTrue(toggleOnLabelAlpha(travel) in 0f..1f)
            assertTrue(toggleOffLabelAlpha(travel) in 0f..1f)
        }
    }
}
