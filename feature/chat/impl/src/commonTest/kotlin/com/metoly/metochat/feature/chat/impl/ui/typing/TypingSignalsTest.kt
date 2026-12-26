@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.typing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class TypingSignalsTest {

    @Test
    fun typingIsRateLimitedRepeatedAndStopsWhenIdle() = runTest {
        val edits = MutableSharedFlow<Boolean>()
        val signals = mutableListOf<Pair<Long, Boolean>>()
        backgroundScope.launch {
            edits.toTypingSignals(idle = 4.seconds, heartbeat = 3.seconds).collect { signals += currentTime to it }
        }
        runCurrent()

        // A keystroke every 500 ms for 7 seconds.
        repeat(14) {
            edits.emit(true)
            advanceTimeBy(500.milliseconds)
        }
        advanceTimeBy(10.seconds)

        assertEquals(listOf(0L to true, 3_000L to true, 6_000L to true, 9_000L to true, 10_500L to false), signals)
    }

    @Test
    fun clearingTheFieldStopsAtOnce() = runTest {
        val edits = MutableSharedFlow<Boolean>()
        val signals = mutableListOf<Boolean>()
        backgroundScope.launch { edits.toTypingSignals(idle = 4.seconds, heartbeat = 3.seconds).collect { signals += it } }
        runCurrent()

        edits.emit(true)
        runCurrent()
        edits.emit(false)
        runCurrent()

        assertEquals(listOf(true, false), signals)
    }
}
