@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.realtime

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class RealtimeTimingsTest {

    private val timings = RealtimeTimings(firstRetryDelay = 1.seconds, maxRetryDelay = 30.seconds)

    @Test
    fun retryDelayDoublesPerConsecutiveFailure() {
        assertEquals(1.seconds, timings.retryDelay(failures = 1))
        assertEquals(2.seconds, timings.retryDelay(failures = 2))
        assertEquals(4.seconds, timings.retryDelay(failures = 3))
        assertEquals(16.seconds, timings.retryDelay(failures = 5))
    }

    @Test
    fun retryDelayIsCapped() {
        assertEquals(30.seconds, timings.retryDelay(failures = 6))
        assertEquals(30.seconds, timings.retryDelay(failures = 1_000))
    }

    @Test
    fun retryDelayTreatsNonPositiveFailuresAsTheFirst() {
        assertEquals(1.seconds, timings.retryDelay(failures = 0))
    }
}
