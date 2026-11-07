package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.ui.semantics.CustomAccessibilityAction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MessageBubbleAccessibilityActionsTest {

    @Test
    fun aBubbleWithoutReplyOrLinksHasNoCustomActions() {
        val actions = chatBubbleCustomActions(
            canReply = false,
            replyActionLabel = "Reply",
            onReply = {},
            linkActions = emptyList(),
            includeLinks = true,
        )
        assertTrue(actions.isEmpty())
    }

    @Test
    fun theReplyActionRunsAndReportsHandled() {
        var replies = 0
        val actions = chatBubbleCustomActions(
            canReply = true,
            replyActionLabel = "Reply",
            onReply = { replies++ },
            linkActions = emptyList(),
            includeLinks = true,
        )
        assertEquals(1, actions.size)
        assertEquals("Reply", actions[0].label)
        assertTrue(actions[0].action())
        assertEquals(1, replies)
    }

    @Test
    fun linkActionsFollowTheReplyInReadingOrderAndKeepTheirInstances() {
        var opened = ""
        val first = CustomAccessibilityAction("Open example.com") { opened = "first"; true }
        val second = CustomAccessibilityAction("Open metoly.app") { opened = "second"; true }
        val actions = chatBubbleCustomActions(
            canReply = true,
            replyActionLabel = "Reply",
            onReply = {},
            linkActions = listOf(first, second),
            includeLinks = true,
        )
        assertEquals(listOf("Reply", "Open example.com", "Open metoly.app"), actions.map { it.label })
        assertSame(first, actions[1])
        assertSame(second, actions[2])
        assertTrue(actions[2].action())
        assertEquals("second", opened)
    }

    @Test
    fun selectionModeDropsEveryCustomAction() {
        val link = CustomAccessibilityAction("Open example.com") { true }
        val actions = chatBubbleCustomActions(
            canReply = false,
            replyActionLabel = "Reply",
            onReply = {},
            linkActions = listOf(link),
            includeLinks = false,
        )
        assertTrue(actions.isEmpty())
    }

    @Test
    fun replyAndLinksCanBeIncludedIndependently() {
        val link = CustomAccessibilityAction("Open example.com") { true }
        val onlyReply = chatBubbleCustomActions(true, "Reply", {}, listOf(link), false)
        assertEquals(listOf("Reply"), onlyReply.map { it.label })
        val onlyLinks = chatBubbleCustomActions(false, "Reply", {}, listOf(link), true)
        assertEquals(1, onlyLinks.size)
        assertSame(link, onlyLinks[0])
    }
}
