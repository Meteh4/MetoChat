package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.spring
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.mutableStateOf
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel

/**
 * Spring choreography of [MetoRangeSliderMotion] on a deterministic frame clock (R-COMP-51).
 */
class MetoRangeSliderMotionTest {

    private val clock = BroadcastFrameClock()
    private val scope = CoroutineScope(Dispatchers.Unconfined + clock + Job())
    private var now = 0L

    @AfterTest
    fun tearDown() = scope.cancel()

    private fun motion(start: Float = 0.2f, end: Float = 0.8f, playhead: Float = 0.2f) = MetoRangeSliderMotion(
        initialStart = start,
        initialEnd = end,
        initialPlayhead = playhead,
        spec = thumbSpring(spring(dampingRatio = 0.8f, stiffness = 380f)),
        scope = scope,
    )

    private fun frames(count: Int) = repeat(count) {
        now += FRAME_NANOS
        clock.sendFrame(now)
    }

    @Test
    fun `resetting the range springs both handles smoothly back to the ends`() {
        val motion = motion(start = 0.25f, end = 0.75f)
        motion.settleRangeTo(0f, 1f)
        assertEquals(0.25f, motion.startFraction, 0.001f)
        assertEquals(0.75f, motion.endFraction, 0.001f)
        frames(3)
        assertTrue(motion.startFraction in 0.01f..0.24f)
        assertTrue(motion.endFraction in 0.76f..0.99f)
        frames(SETTLE_FRAMES)
        assertEquals(0f, motion.startFraction, 0.0005f)
        assertEquals(1f, motion.endFraction, 0.0005f)
    }

    @Test
    fun `holding and panning the window moves both handles synchronously`() {
        val motion = motion(start = 0.2f, end = 0.5f)
        motion.holdThumb(MetoRangeActiveThumb.Window, startAt = 0.2f, endAt = 0.5f, playheadAt = 0.2f)
        motion.moveThumbTo(MetoRangeActiveThumb.Window, startAt = 0.35f, endAt = 0.65f, playheadAt = 0.35f)
        assertEquals(0.35f, motion.startFraction, 0.001f)
        assertEquals(0.65f, motion.endFraction, 0.001f)

        motion.releaseThumb(
            thumb = MetoRangeActiveThumb.Window,
            restStart = mutableStateOf(0.35f),
            restEnd = mutableStateOf(0.65f),
            restPlayhead = mutableStateOf(0.35f),
        )
        frames(SETTLE_FRAMES)
        assertEquals(0.35f, motion.startFraction, 0.001f)
        assertEquals(0.65f, motion.endFraction, 0.001f)
    }

    @Test
    fun `a playhead that ticks every frame glides within the kept window`() {
        val motion = motion(start = 0.2f, end = 0.8f, playhead = 0.2f)
        repeat(30) { tick ->
            motion.settlePlayheadTo(0.2f + (tick + 1) * 0.005f)
            frames(1)
        }
        assertTrue(motion.playheadFraction > 0.25f && motion.playheadFraction <= 0.8f)
    }

    private companion object {
        const val FRAME_NANOS = 16_000_000L
        const val SETTLE_FRAMES = 125
    }
}
