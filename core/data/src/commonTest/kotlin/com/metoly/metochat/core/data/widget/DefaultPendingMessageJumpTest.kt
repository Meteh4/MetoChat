@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.widget

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DefaultPendingMessageJumpTest {

    @Test
    fun aRequestIsSeenByTheChatThatOpensAndThenConsumed() = runTest {
        val jumps = DefaultPendingMessageJump()
        jumps.request("c1", "m7")

        assertEquals("m7", jumps.observe("c1").first())
        assertEquals("m7", jumps.consume("c1"))
        assertNull(jumps.consume("c1"))
    }

    @Test
    fun eachConversationHasItsOwnSlot() = runTest {
        val jumps = DefaultPendingMessageJump()
        jumps.request("c1", "m1")
        jumps.request("c2", "m2")

        assertEquals("m1", jumps.consume("c1"))
        assertEquals("m2", jumps.consume("c2"))
        assertNull(jumps.consume("c1"))
    }

    @Test
    fun tappingTheSameMessageTwiceIsTwoDistinctEvents() = runTest {
        val jumps = DefaultPendingMessageJump()
        jumps.request("c1", "m1")
        val first = jumps.observe("c1").first()
        jumps.consume("c1")
        jumps.request("c1", "m1")
        val second = jumps.observe("c1").first()

        assertEquals("m1", first)
        assertEquals("m1", second)
    }

    @Test
    fun abandonedRequestsAreBounded() = runTest {
        val jumps = DefaultPendingMessageJump()
        repeat(50) { index -> jumps.request("c$index", "m$index") }

        // The oldest slots are evicted, but the newest request is always kept.
        assertEquals("m49", jumps.consume("c49"))
        assertNull(jumps.consume("c0"))
    }
}
