@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.local

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

/**
 * P01-028: an erase waits for the work this owner started, and notices when the work refuses to stop.
 *
 * The interesting case is the second one. Cancellation is cooperative, so a registry that only *sends* cancellation would report success while a job is still running —
 * and that job may still be writing to the tables the erase is about to clear.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OwnerWorkRegistryTest {

    @Test
    fun registeredWorkIsCancelledAndAwaited() = runTest {
        val registry = OwnerWorkRegistry()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        try {
            var stopped = false
            registry.track(
                scope.launch {
                    try {
                        delay(60.seconds)
                    } finally {
                        stopped = true
                    }
                },
            )

            assertTrue(registry.cancelAndAwait(), "a cancellable job was not awaited to completion")
            assertTrue(stopped, "the erase was told the work had stopped before it had")
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun workThatIgnoresCancellationIsReportedRatherThanAssumedStopped() = runTest {
        val registry = OwnerWorkRegistry()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        try {
            registry.track(
                scope.launch {
                    try {
                        delay(60.seconds)
                    } finally {
                        withContext(NonCancellable) { delay(10.seconds) }
                    }
                },
            )

            assertFalse(registry.cancelAndAwait(), "a job that ignored cancellation was reported as stopped")
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun workCancelledByAnEraseIsStartedAgainForTheNextOwner() = runTest {
        // The half that keeps a feature alive: an observer cancelled by the erase must come back, or a single account switch silently removes it.
        val registry = OwnerWorkRegistry()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        try {
            var starts = 0
            registry.trackRestartable(
                RestartableWork {
                    starts += 1
                    scope.launch { delay(60.seconds) }
                },
            )
            assertTrue(registry.cancelAndAwait(), "the registered work was not awaited")

            registry.restartAll()

            assertTrue(starts == 2, "the work was started $starts times; a cancel must be followed by a start for the next owner")
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun anEraseWithNothingToCancelDoesNotWait() = runTest {
        assertTrue(OwnerWorkRegistry().cancelAndAwait(), "an empty registry reported work it did not have")
    }
}
