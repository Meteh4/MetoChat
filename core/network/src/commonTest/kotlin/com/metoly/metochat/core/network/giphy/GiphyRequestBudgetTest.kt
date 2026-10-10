package com.metoly.metochat.core.network.giphy

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

class GiphyRequestBudgetTest {

    @Test
    fun leavesHeadroomAndReleasesCallsAfterTheSlidingHour() = runTest {
        val clock = MutableTestClock(Instant.fromEpochMilliseconds(0))
        val budget = GiphyRequestBudget(clock = clock, maxRequests = 2, windowMillis = 1_000)

        assertTrue(budget.tryAcquire())
        assertTrue(budget.tryAcquire())
        assertFalse(budget.tryAcquire())

        clock.instant = Instant.fromEpochMilliseconds(1_000)
        assertTrue(budget.tryAcquire())
    }

    private class MutableTestClock(var instant: Instant) : Clock {
        override fun now(): Instant = instant
    }
}
