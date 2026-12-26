@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MetoLoadingMorphTest {

    @Test
    fun `the loop has no seam - one full turn lands back on its first shape`() {
        assertEquals(morphFrameAt(0f), morphFrameAt(1f))
        assertEquals(morphFrameAt(0.25f), morphFrameAt(1.25f))
    }

    @Test
    fun `the cycle opens on its first keyframe, with nothing of the next one yet`() {
        val frame = morphFrameAt(0f)
        assertEquals(MetoMorphCycle.first().lobes, frame.firstLobes)
        assertEquals(MetoMorphCycle.first().depth, frame.firstDepth)
        assertEquals(0f, frame.secondDepth)
    }

    @Test
    fun `halfway through a segment both shapes are half present`() {
        val segment = 1f / MetoMorphCycle.size
        val frame = morphFrameAt(segment / 2f)
        assertEquals(MetoMorphCycle[0].depth / 2f, frame.firstDepth, absoluteTolerance = 0.001f)
        assertEquals(MetoMorphCycle[1].depth / 2f, frame.secondDepth, absoluteTolerance = 0.001f)
        assertEquals(MetoMorphCycle[1].lobes, frame.secondLobes)
    }

    @Test
    fun `each segment ends on the keyframe after it`() {
        val segment = 1f / MetoMorphCycle.size
        MetoMorphCycle.indices.forEach { index ->
            val frame = morphFrameAt((index + 0.99f) * segment)
            val next = MetoMorphCycle[(index + 1) % MetoMorphCycle.size]
            assertEquals(MetoMorphCycle[index].lobes, frame.firstLobes)
            assertEquals(next.lobes, frame.secondLobes)
            // The cross-fade has all but finished: the outgoing shape is gone, the next one is here.
            assertEquals(0f, frame.firstDepth, absoluteTolerance = 0.01f)
            assertEquals(next.depth, frame.secondDepth, absoluteTolerance = 0.01f)
        }
    }

    @Test
    fun `the blend eases out of a keyframe and into the next one`() {
        assertEquals(0f, morphEase(0f))
        assertEquals(0.5f, morphEase(0.5f), absoluteTolerance = 0.001f)
        assertEquals(1f, morphEase(1f))
        // Clamped, so a stray progress value cannot invert the cross-fade.
        assertEquals(0f, morphEase(-2f))
        assertEquals(1f, morphEase(3f))
    }

    @Test
    fun `a shape with no depth is a plain circle at every angle`() {
        val circle = morphFrameAt(0f)
        listOf(0f, 0.7f, 1.9f, 3.14159f, 5.5f).forEach { angle ->
            assertEquals(1f, morphRadius(circle, angle), absoluteTolerance = 0.0001f)
        }
    }

    @Test
    fun `the outline never collapses or spikes past its own depth budget`() {
        val budget = MAX_DEPTH + 0.001f
        val steps = 240
        for (step in 0 until steps) {
            val frame = morphFrameAt(step.toFloat() / steps)
            for (angle in 0 until steps) {
                val radius = morphRadius(frame, angle.toFloat() / steps * (2f * PI.toFloat()))
                assertTrue(radius > 0f, "the outline collapsed at progress $step")
                assertTrue(
                    abs(radius - 1f) <= budget,
                    "radius $radius escapes the depth budget at progress $step",
                )
            }
        }
    }

    @Test
    fun `every keyframe is a whole, positive lobe count so the outline closes on itself`() {
        assertTrue(MetoMorphCycle.isNotEmpty())
        MetoMorphCycle.forEach { keyframe ->
            assertTrue(keyframe.lobes > 0, "lobes must be positive, was ${keyframe.lobes}")
            assertTrue(keyframe.depth >= 0f, "depth must not be negative, was ${keyframe.depth}")
            assertTrue(keyframe.depth <= MAX_DEPTH, "depth ${keyframe.depth} exceeds the budget")
        }
    }

    @Test
    fun `each morph step turns the shape exactly one full turn`() {
        val segment = 1f / MetoMorphCycle.size
        MetoMorphCycle.indices.forEach { index ->
            assertEquals(index * TURN_DEGREES, morphTurnAt(index * segment), absoluteTolerance = 0.05f)
            // Just short of the next keyframe: the step has spent its whole turn, and no more.
            assertEquals((index + 1) * TURN_DEGREES, morphTurnAt((index + 0.999f) * segment), absoluteTolerance = 0.05f)
        }
    }

    @Test
    fun `the turn wraps with the cycle, so the angle has no seam either`() {
        assertEquals(0f, morphTurnAt(0f))
        assertEquals(0f, morphTurnAt(1f), absoluteTolerance = 0.001f)
        assertEquals(morphTurnAt(0.25f), morphTurnAt(1.25f), absoluteTolerance = 0.001f)
        // One turn per keyframe across a whole cycle.
        assertEquals(MetoMorphCycle.size * TURN_DEGREES, morphTurnAt(0.999f), absoluteTolerance = 1f)
    }

    @Test
    fun `the turn overshoots and rebounds once, which is the bounce`() {
        assertEquals(0f, turnBounce(0f))
        assertEquals(1f, turnBounce(1f))
        val samples = (1..999).map { turnBounce(it / 1000f) }
        val peak = samples.max()
        assertTrue(peak > 1.05f, "the turn must whip past its target, peak was $peak")
        assertTrue(peak < 1.2f, "the overshoot must stay a bounce, peak was $peak")
        // It comes back under its target once and then holds: a rebound, not an endless wobble.
        val rebound = samples.dropWhile { it < peak }.min()
        assertTrue(rebound < 1f, "the turn must settle back through its target, lowest was $rebound")
        assertTrue(rebound > 0.95f, "the rebound must stay small, lowest was $rebound")
    }

    @Test
    fun `the bounce is clamped, so a stray progress value cannot unwind the shape`() {
        assertEquals(0f, turnBounce(-3f))
        assertEquals(1f, turnBounce(4f))
    }

    @Test
    fun `the turn settles inside its step and holds there`() {
        // Material 3's spring finishes inside its morph interval and the shape holds before it
        // changes again; the last part of a step is that hold.
        assertTrue(abs(turnBounce(0.7f) - 1f) < 0.02f, "was ${turnBounce(0.7f)}")
        assertTrue(abs(turnBounce(0.85f) - 1f) < 0.01f, "was ${turnBounce(0.85f)}")
        assertTrue(abs(turnBounce(0.999f) - 1f) < 0.001f, "was ${turnBounce(0.999f)}")
    }

    @Test
    fun `the normaliser is the largest radius any frame can reach`() {
        assertEquals(1f + MetoMorphCycle.maxOf { it.depth }, MetoMorphNormaliser)
        assertTrue(MetoMorphNormaliser > 1f)
    }
}
