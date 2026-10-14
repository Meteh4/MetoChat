package com.metoly.metochat.core.designsystem.component

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The toggle's motion is one travel fraction, so the mappings that read it are pure and clamped and
 * can be reasoned about without rendering anything (R-COMP-39).
 */
class MetoGlassToggleTest {

    @Test
    fun `the indicator stretches only while it travels, most at mid-travel`() {
        assertEquals(0f, travelStretch(0f))
        assertEquals(0f, travelStretch(1f), absoluteTolerance = 0.000001f)
        val mid = travelStretch(0.5f)
        assertTrue(mid > 0.1f, "mid-travel must stretch visibly, was $mid")
        assertTrue(mid <= 0.12f, "the stretch must keep the lens' cap, was $mid")
        // Symmetric: leaving and arriving read the same.
        assertEquals(travelStretch(0.25f), travelStretch(0.75f), absoluteTolerance = 0.000001f)
    }

    @Test
    fun `a stray travel value cannot stretch the indicator past its cap`() {
        val cap = 0.12f + 0.000001f
        listOf(-4f, -0.5f, 1.5f, 9f).forEach { travel ->
            assertTrue(travelStretch(travel) in 0f..cap, "stretch escaped at travel $travel")
        }
    }

    @Test
    fun `the captions cross-fade exactly once across the travel`() {
        assertEquals(1f, toggleOnLabelAlpha(0f))
        assertEquals(0f, toggleOffLabelAlpha(0f))
        assertEquals(0f, toggleOnLabelAlpha(1f))
        assertEquals(1f, toggleOffLabelAlpha(1f))
        assertEquals(toggleOnLabelAlpha(0.5f), toggleOffLabelAlpha(0.5f), absoluteTolerance = 0.000001f)
        // One caption fades out as the other fades in: together they always sum to one.
        listOf(0.1f, 0.33f, 0.66f, 0.9f).forEach { travel ->
            assertEquals(1f, toggleOnLabelAlpha(travel) + toggleOffLabelAlpha(travel), absoluteTolerance = 0.000001f)
        }
    }

    @Test
    fun `the captions hold at their ends for travel values outside the track`() {
        assertEquals(1f, toggleOnLabelAlpha(-2f))
        assertEquals(0f, toggleOffLabelAlpha(-2f))
        assertEquals(0f, toggleOnLabelAlpha(3f))
        assertEquals(1f, toggleOffLabelAlpha(3f))
    }

    @Test
    fun `the ON caption owns the checked end, where the indicator is absent`() {
        // Checked is travel 0: the indicator rests left, so the right-hand ON caption is the one lit.
        assertTrue(toggleOnLabelAlpha(0f) > toggleOffLabelAlpha(0f))
        assertTrue(toggleOffLabelAlpha(1f) > toggleOnLabelAlpha(1f))
        // And neither caption ever goes translucent-negative or past full.
        (0..100).forEach { step ->
            val travel = step / 100f
            assertTrue(toggleOnLabelAlpha(travel) in 0f..1f)
            assertTrue(toggleOffLabelAlpha(travel) in 0f..1f)
        }
    }
}
