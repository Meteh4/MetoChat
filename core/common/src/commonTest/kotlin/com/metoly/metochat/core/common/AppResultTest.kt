@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.common

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppResultTest {

    @Test
    fun mapTransformsSuccessValue() {
        val result: AppResult<Int, String> = AppResult.Success(2)
        assertEquals(AppResult.Success(4), result.map { it * 2 })
    }

    @Test
    fun mapKeepsFailure() {
        val result: AppResult<Int, String> = AppResult.Failure("boom")
        assertEquals(AppResult.Failure("boom"), result.map { it * 2 })
    }

    @Test
    fun getOrNullReturnsNullForFailure() {
        val result: AppResult<Int, String> = AppResult.Failure("boom")
        assertNull(result.getOrNull())
        assertEquals("boom", result.errorOrNull())
    }

    @Test
    fun suspendRunCatchingWrapsErrors() = runTest {
        val result = suspendRunCatching { error("failure") }
        assertTrue(result.isFailure)
    }

    @Test
    fun suspendRunCatchingRethrowsCancellation() = runTest {
        assertFailsWith<CancellationException> {
            suspendRunCatching { throw CancellationException("cancelled") }
        }
    }
}
