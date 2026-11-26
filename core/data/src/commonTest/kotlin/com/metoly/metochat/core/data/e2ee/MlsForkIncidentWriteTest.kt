@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest

class MlsForkIncidentWriteTest {
    @Test
    fun returnsTheStoreResultAndRunsTheWriteOnce() = runTest {
        for (result in listOf(true, false)) {
            var calls = 0
            assertEquals(result, recordForkIncidentSafely { calls++; result })
            assertEquals(1, calls)
        }
    }

    @Test
    fun exceptionIsARefusedIncidentWriteNotAnException() = runTest {
        var calls = 0
        assertEquals(false, recordForkIncidentSafely { calls++; error("simulated storage failure") })
        assertEquals(1, calls)
    }

    @Test
    fun cancellationStillPropagates() = runTest {
        assertFailsWith<CancellationException> {
            recordForkIncidentSafely { throw CancellationException("cancelled") }
        }
    }
}
