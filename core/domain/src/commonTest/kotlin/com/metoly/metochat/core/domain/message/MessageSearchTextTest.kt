@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.LinkPreview
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessagePoll
import com.metoly.metochat.core.model.message.MessagePollOption
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class MessageSearchTextTest {
    @Test
    fun `matches text case-insensitively after trimming and capping the query`() {
        val message = message(MessageContent.Text("Meet at the Café"))

        assertTrue(MessageSearchText.matches(message, "  café  "))
        assertTrue(MessageSearchText.matches(message, "CAFÉ"))
        assertFalse(MessageSearchText.matches(message, "   "))
        assertEquals(64, MessageSearchText.normalizeQuery("x".repeat(100)).length)
    }

    @Test
    fun `matches location labels and poll questions`() {
        assertTrue(MessageSearchText.matches(message(MessageContent.Location(GeoPoint(1.0, 2.0), "Central Park")), "park"))
        val poll = MessagePoll(question = "Weekend plan?", multiple = false, options = listOf(MessagePollOption("a", "Hike")))
        assertTrue(MessageSearchText.matches(message(MessageContent.Poll(poll)), "weekend"))
    }

    @Test
    fun `matches unfurled link metadata like the server search`() {
        val message = message(MessageContent.Text("https://example.com")).copy(
            linkPreview = LinkPreview(
                url = "https://example.com",
                domain = "example.com",
                title = "Example Title",
                description = "A useful description",
                siteName = "Example Site",
            ),
        )

        assertTrue(MessageSearchText.matches(message, "useful"))
        assertTrue(MessageSearchText.matches(message, "example site"))
        assertTrue(MessageSearchText.matches(message, "example.com"))
        assertEquals("Example Title · https://example.com", MessageSearchText.snippet(message))
    }

    @Test
    fun `deleted sealed and unreadable messages never match`() {
        assertFalse(MessageSearchText.matches(message(MessageContent.Deleted), "message"))
        assertFalse(MessageSearchText.matches(message(MessageContent.Encrypted("cipher", "nonce", "key")), "message"))
        assertFalse(MessageSearchText.matches(message(MessageContent.Unsupported), "message"))
        assertNull(MessageSearchText.snippet(message(MessageContent.Encrypted("cipher", "nonce", "key"))))
    }

    private fun message(content: MessageContent) = Message(
        id = MessageId("message-1"),
        clientId = ClientMessageId("client-1"),
        conversationId = ConversationId("conversation-1"),
        senderId = UserId("peer"),
        content = content,
        sentAt = Instant.parse("2026-10-29T10:00:00Z"),
    )
}
