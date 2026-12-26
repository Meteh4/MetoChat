@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.realtime

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class TopicLocksTest {

    @Test
    fun holdersOfTheSameTopicRunOneAfterAnother() = runTest {
        val locks = TopicLocks()
        val events = mutableListOf<String>()
        val releaseFirst = CompletableDeferred<Unit>()

        launch {
            locks.withLock("conversation:1") {
                events += "first joined"
                releaseFirst.await()
                events += "first left"
            }
        }
        launch { locks.withLock("conversation:1") { events += "second joined" } }
        runCurrent()
        assertEquals(listOf("first joined"), events)

        releaseFirst.complete(Unit)
        runCurrent()
        assertEquals(listOf("first joined", "first left", "second joined"), events)
    }

    @Test
    fun differentTopicsDoNotWaitForEachOther() = runTest {
        val locks = TopicLocks()
        val events = mutableListOf<String>()
        val never = CompletableDeferred<Unit>()

        val first = launch { locks.withLock("inbox:1") { never.await() } }
        launch { locks.withLock("inbox:2") { events += "other topic joined" } }
        runCurrent()

        assertEquals(listOf("other topic joined"), events)
        first.cancel()
    }

    @Test
    fun aCancelledHolderReleasesTheTopic() = runTest {
        val locks = TopicLocks()
        val events = mutableListOf<String>()
        val never = CompletableDeferred<Unit>()

        val first = launch { locks.withLock("online-users") { never.await() } }
        runCurrent()
        first.cancel()
        launch { locks.withLock("online-users") { events += "joined after cancellation" } }
        runCurrent()

        assertEquals(listOf("joined after cancellation"), events)
    }
}
