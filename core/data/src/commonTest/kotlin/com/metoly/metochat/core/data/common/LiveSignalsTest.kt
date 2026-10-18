@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.common

import co.touchlab.kermit.Logger
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class LiveSignalsTest {

    @Test
    fun aFailedSubscriptionListensAgainAfterABackoff() = runTest {
        var subscriptions = 0
        val signals = flow {
            subscriptions++
            if (subscriptions < 3) throw IllegalStateException("channel closed")
            emit(Unit)
        }

        val received = signals.keepListening(Logger.withTag("LiveSignalsTest"), description = "test").toList()

        assertEquals(listOf(Unit), received)
        assertEquals(3, subscriptions)
        // 2 s after the first failure, 4 s after the second.
        assertEquals(6_000, currentTime)
    }
}
