package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.media.LocalFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

class ChatShareIntentsTest {
    private val time = Instant.parse("2026-10-22T12:00:00Z")
    private val file = LocalFile("/cache/photo.jpg", "photo.jpg", 42, "image/jpeg")

    @Test
    fun shareIsDeliveredToSelectedChatAndAcknowledgedOnce() = runTest {
        val intents = ChatOpenIntents()
        val target = ConversationId("target")
        intents.requestShare("share-1", target, "hello", listOf(file), emptyList(), emptyList(), time)
        val received = intents.observe(target).first() as ChatOpenIntent.Share
        assertEquals("hello", received.text)
        assertEquals(listOf(file), received.media)
        intents.acknowledgeShare(received)
        assertEquals("share-1", intents.delivered.value)
        intents.completeShare("share-1")
        assertEquals(setOf("share-1"), intents.completed.value)
        intents.acknowledgeCompletion("share-1")
        assertEquals(emptySet(), intents.completed.value)
        intents.acknowledgeShare(received)
        assertEquals("share-1", intents.delivered.value)
    }

    @Test
    fun messageJumpCannotReplacePendingShare() = runTest {
        val intents = ChatOpenIntents()
        val target = ConversationId("target")
        intents.requestShare("share-2", target, "hello", emptyList(), emptyList(), listOf(file), time)
        intents.requestJumpToMessage(ConversationId("other"), "message", time)
        val received = intents.observe(target).first() as ChatOpenIntent.Share
        assertEquals(listOf(file), received.documents)
        intents.cancelShare(received.id)
        assertNull(intents.delivered.value)
    }
}
