@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.spring
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The thumb's motion, driven frame by frame on a test clock: who owns the thumb — the caller's
 * value or a finger — changes hands synchronously, so a hold and a release in one frame (a tap)
 * can never leave the thumb in a finger's hold; the thumb never jumps at a hand-over; a value
 * that ticks every frame (a playing video) keeps the thumb moving instead of restarting its
 * spring; and a tick smaller than a spring's usual threshold is animated, not snapped to
 * (R-COMP-51).
 */
class MetoSliderMotionTest {

    private val clock = BroadcastFrameClock()
    private val scope = CoroutineScope(Dispatchers.Unconfined + clock + Job())
    private var now = 0L

    @AfterTest
    fun tearDown() = scope.cancel()

    private fun motion(at: Float) = MetoSliderMotion(initial = at, spec = spring(), scope = scope)

    /** Advances [count] frames of 16ms, running every spring under way. */
    private fun frames(count: Int) = repeat(count) {
        now += FRAME_NANOS
        clock.sendFrame(now)
    }

    @Test
    fun `a value from outside springs the thumb there without a jump`() {
        val motion = motion(0.2f)
        motion.settleTo(0.8f)
        assertEquals(0.2f, motion.fraction, 0.001f)
        frames(2)
        assertTrue(motion.fraction > 0.2f && motion.fraction < 0.8f, "the thumb is on its way")
        frames(SETTLE_FRAMES)
        assertEquals(0.8f, motion.fraction, 0.001f)
    }

    @Test
    fun `a value that changes every frame keeps the thumb moving`() {
        val motion = motion(0f)
        repeat(60) { tick ->
            motion.settleTo(0.5f + tick * 0.001f)
            frames(1)
        }
        assertTrue(motion.fraction > 0.3f, "a value ticking every frame must not stall the thumb")
    }

    @Test
    fun `a value that creeps below a hundredth of the track glides rather than snaps`() {
        // The scheme's spatial spring as a slider receives it: no threshold of its own.
        val scheme = spring<Float>(dampingRatio = 0.8f, stiffness = 380f)
        val motion = MetoSliderMotion(initial = 0.5f, spec = thumbSpring(scheme), scope = scope)
        motion.settleTo(0.502f)
        // The first frame starts the spring; the second is its first step.
        frames(2)
        val place = motion.fraction
        assertTrue(place > 0.5f && place < 0.502f, "a change under the usual threshold must animate, not snap: $place")
        frames(SETTLE_FRAMES)
        assertEquals(0.502f, motion.fraction, 0.0001f)
    }

    @Test
    fun `a tap held and released in one frame leaves the thumb free`() {
        val motion = motion(0.2f)
        motion.hold(0.8f)
        assertEquals(0.2f, motion.fraction, 0.001f, "the thumb glides to the finger, it never jumps")
        motion.release(rest = mutableStateOf(0.8f))
        assertEquals(0.2f, motion.fraction, 0.001f, "a release takes the thumb where it is")
        frames(SETTLE_FRAMES)
        assertEquals(0.8f, motion.fraction, 0.001f)
        // The thumb is the caller's again: a value from outside moves it.
        motion.settleTo(0.3f)
        frames(SETTLE_FRAMES)
        assertEquals(0.3f, motion.fraction, 0.001f)
    }

    @Test
    fun `a held thumb follows the finger and ignores the value until it is let go`() {
        val motion = motion(0.5f)
        motion.hold(0.5f)
        motion.moveTo(0.6f)
        assertEquals(0.6f, motion.fraction, 0.001f)
        motion.settleTo(0.1f)
        frames(SETTLE_FRAMES)
        assertEquals(0.6f, motion.fraction, 0.001f, "a held thumb stays with the finger")
        motion.release(rest = mutableStateOf(0.6f))
        motion.settleTo(0.1f)
        frames(SETTLE_FRAMES)
        assertEquals(0.1f, motion.fraction, 0.001f)
    }

    @Test
    fun `a finger that takes a springing thumb takes it where it is`() {
        val motion = motion(0f)
        motion.settleTo(1f)
        frames(5)
        val place = motion.fraction
        assertTrue(place > 0f && place < 1f, "the thumb is mid-spring")
        motion.hold(0.5f)
        assertEquals(place, motion.fraction, 0.001f, "the hold takes the thumb where it is")
        frames(SETTLE_FRAMES)
        assertEquals(0.5f, motion.fraction, 0.001f)
    }

    @Test
    fun `after a release the thumb settles on the caller's value when that differs`() {
        val motion = motion(0f)
        motion.hold(0.7f)
        motion.release(rest = mutableStateOf(0.75f))
        frames(SETTLE_FRAMES * 2)
        assertEquals(0.75f, motion.fraction, 0.001f)
    }

    private companion object {
        const val FRAME_NANOS = 16_000_000L

        /** Frames a default spring takes to come to rest, with room to spare: two seconds. */
        const val SETTLE_FRAMES = 125
    }
}
