@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.audio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AudioProgressClockTest {

    @Test
    fun `whole-second samples move the position smoothly between them`() {
        // The iOS player reports its position as whole seconds (CMTime value / timescale),
        // once a second. Read tick by tick, that clock ticks; the position must glide at 1x.
        val clock = AudioProgressClock()
        clock.reset(positionMillis = 0L, nowMillis = 0L)
        var now = 0L
        var previous = 0L
        var biggestStep = 0L
        repeat(125) {
            now += TICK
            clock.tick(nowMillis = now, sampleMillis = wholeSeconds(now), isAdvancing = true, durationMillis = 10_000L)
            biggestStep = maxOf(biggestStep, clock.positionMillis - previous)
            previous = clock.positionMillis
        }
        assertTrue(biggestStep < 100L, "the position moved in steps of ${biggestStep}ms")
        assertTrue(clock.positionMillis in 1_980L..2_020L, "played ~2s of wall time: ${clock.positionMillis}ms")
    }

    @Test
    fun `a seek holds its target until the player's clock moves and plays on from there`() {
        val clock = AudioProgressClock()
        clock.reset(positionMillis = 0L, nowMillis = 0L)
        clock.tick(nowMillis = 16L, sampleMillis = 0L, isAdvancing = true, durationMillis = 60_000L)
        clock.seekTo(targetMillis = 5_200L, nowMillis = 32L)
        assertEquals(5_200L, clock.positionMillis)
        // The player still reads the old position until the seek lands: the position must not move.
        clock.tick(nowMillis = 48L, sampleMillis = 0L, isAdvancing = true, durationMillis = 60_000L)
        assertEquals(5_200L, clock.positionMillis)
        // The seek lands on the target's second (the iOS clock's whole seconds): the target's
        // remainder over the sample is kept, and the position plays on from the target.
        clock.tick(nowMillis = 64L, sampleMillis = 5_000L, isAdvancing = true, durationMillis = 60_000L)
        assertEquals(5_200L, clock.positionMillis)
        clock.tick(nowMillis = 80L, sampleMillis = 5_000L, isAdvancing = true, durationMillis = 60_000L)
        assertTrue(clock.positionMillis in 5_210L..5_230L, "played on from the seek: ${clock.positionMillis}ms")
    }

    @Test
    fun `a paused span never counts as played`() {
        val clock = AudioProgressClock()
        clock.reset(positionMillis = 0L, nowMillis = 0L)
        var now = 0L
        repeat(125) {
            now += TICK
            clock.tick(nowMillis = now, sampleMillis = wholeSeconds(now), isAdvancing = true, durationMillis = 10_000L)
        }
        val played = clock.positionMillis
        assertTrue(played in 1_980L..2_020L, "played ~2s: ${played}ms")
        clock.hold(nowMillis = now)
        now += 5_000L
        clock.hold(nowMillis = now)
        // The player's clock does not move while paused: it still reads where the sound stopped.
        clock.tick(nowMillis = now + TICK, sampleMillis = wholeSeconds(played), isAdvancing = true, durationMillis = 10_000L)
        assertTrue(
            clock.positionMillis - played in 0L..40L,
            "five paused seconds moved the position from $played to ${clock.positionMillis}",
        )
    }

    @Test
    fun `a frozen player clock stops the position at one sample step and steps on without a jump`() {
        val clock = AudioProgressClock()
        clock.reset(positionMillis = 0L, nowMillis = 0L)
        var now = 0L
        // Playing normally into the second second.
        while (now < 1_000L) {
            now += TICK
            clock.tick(nowMillis = now, sampleMillis = wholeSeconds(now), isAdvancing = true, durationMillis = 60_000L)
        }
        // The player's clock freezes although it still reports PLAYING (the iOS state is
        // "rate > 0"): the position may run at most one sample step ahead, then it waits.
        var biggestStep = 0L
        var previous = clock.positionMillis
        repeat(250) {
            now += TICK
            clock.tick(nowMillis = now, sampleMillis = 1_000L, isAdvancing = true, durationMillis = 60_000L)
            biggestStep = maxOf(biggestStep, clock.positionMillis - previous)
            previous = clock.positionMillis
        }
        assertTrue(clock.positionMillis <= 2_000L, "ran past the sample step: ${clock.positionMillis}ms")
        assertTrue(biggestStep < 100L, "moved in steps of ${biggestStep}ms while frozen")
        // The clock resumes at its frozen spot: the next sample step lands where the position waits.
        val waiting = clock.positionMillis
        clock.tick(nowMillis = now + TICK, sampleMillis = 2_000L, isAdvancing = true, durationMillis = 60_000L)
        assertTrue(
            clock.positionMillis - waiting in 0L..40L,
            "the step jumped the position from $waiting to ${clock.positionMillis}",
        )
    }

    @Test
    fun `a new sound lands its first sample at its start`() {
        // A sound started from a scrub can begin away from the player's first read (0).
        val clock = AudioProgressClock()
        clock.reset(positionMillis = 5_000L, nowMillis = 0L)
        assertEquals(5_000L, clock.positionMillis)
        clock.tick(nowMillis = 16L, sampleMillis = 0L, isAdvancing = true, durationMillis = 60_000L)
        assertEquals(5_000L, clock.positionMillis)
        clock.tick(nowMillis = 32L, sampleMillis = 0L, isAdvancing = true, durationMillis = 60_000L)
        assertTrue(clock.positionMillis in 5_000L..5_020L, "runs on from the start: ${clock.positionMillis}ms")
    }

    @Test
    fun `a player that reports no samples still runs the position at 1x`() {
        val clock = AudioProgressClock()
        clock.reset(positionMillis = 0L, nowMillis = 0L)
        var now = 0L
        repeat(125) {
            now += TICK
            clock.tick(nowMillis = now, sampleMillis = null, isAdvancing = true, durationMillis = 10_000L)
        }
        assertTrue(clock.positionMillis in 1_980L..2_020L, "played ~2s: ${clock.positionMillis}ms")
    }

    private companion object {
        const val TICK = 16L

        /** The iOS player's read of a position: the whole seconds it has played. */
        fun wholeSeconds(nowMillis: Long): Long = nowMillis / 1_000L * 1_000L
    }
}
