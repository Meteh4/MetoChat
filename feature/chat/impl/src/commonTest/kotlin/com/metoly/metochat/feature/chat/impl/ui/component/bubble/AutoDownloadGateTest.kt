package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AutoDownloadGateTest {

    @Test
    fun anIdleListAsksForThePhotoRightAway() = runTest {
        var asked = false
        awaitScrollSettled(flowOf(false))
        asked = true
        assertTrue(asked, "A list that is already settled must not delay an automatic download.")
    }

    @Test
    fun aFlingWaitsUntilTheListSettles() = runTest {
        var asked = false
        awaitScrollSettled(flowOf(true, true, false))
        asked = true
        assertTrue(asked, "A still-visible tile must be asked once the list stops moving.")
    }

    @Test
    fun aTileRemovedBeforeTheListSettlesNeverAsks() = runTest {
        var asked = false
        // The list keeps moving: composable disposal cancels the effect exactly like this job.
        val effect = launch {
            awaitScrollSettled(flow { emit(true); awaitCancellation() })
            asked = true
        }
        effect.cancelAndJoin()
        assertFalse(asked, "A tile flung past must not leave an automatic download behind.")
    }

    @Test
    fun onlyTheFirstSettledMomentIsConsumed() = runTest {
        var signals = 0
        awaitScrollSettled(flowOf(true, false, true, false).onEach { signals++ })
        assertEquals(2, signals, "One ask per photo: a later fling must not trigger a second one.")
    }
}
