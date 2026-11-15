@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.OutgoingMessage
import com.metoly.metochat.core.model.message.OutgoingMessageStatus
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.time.Instant

class MessageTimelineAssemblerTest {

    @Test
    fun outboxProgressReusesConfirmedIdsForTheSameStoredWindow() {
        val storedRow = Message(
            id = MessageId("stored"),
            clientId = ClientMessageId("confirmed"),
            conversationId = ConversationId("conversation"),
            senderId = UserId("me"),
            content = MessageContent.Text("already stored"),
            sentAt = Instant.parse("2026-11-01T10:00:00Z"),
        )
        val storedMessages = CountingMessages(listOf(storedRow))
        val page = PagedList(items = storedMessages, hasMore = true, isLoaded = true)
        val confirmed = outgoing("confirmed", 0.2f)
        val pending = outgoing("pending", 0.3f)
        val assembler = MessageTimelineAssembler(viewerId = "me")

        val first = assembler.of(page, listOf(confirmed, pending))
        val readsAfterFirst = storedMessages.reads
        val updated = assembler.of(
            page,
            listOf(
                confirmed.copy(status = OutgoingMessageStatus.Uploading(0.6f)),
                pending.copy(status = OutgoingMessageStatus.Uploading(0.7f)),
            ),
        )

        assertEquals(listOf("pending"), first.outgoing.map { it.clientId.value })
        assertEquals(readsAfterFirst, storedMessages.reads)
        assertSame(storedMessages, updated.messages)
        assertEquals(listOf("pending"), updated.outgoing.map { it.clientId.value })
        assertEquals(0.7f, (updated.outgoing.single().status as OutgoingMessageStatus.Uploading).progress)
    }

    @Test
    fun deliveryUnknownCollisionRemainsVisibleAlongsideTheOlderStoredRow() {
        val storedRow = Message(
            id = MessageId("stored"),
            clientId = ClientMessageId("same-client"),
            conversationId = ConversationId("conversation"),
            senderId = UserId("me"),
            content = MessageContent.Text("older row"),
            sentAt = Instant.parse("2026-11-01T10:00:00Z"),
        )
        val disputed = outgoing("same-client", 0f).copy(
            status = OutgoingMessageStatus.Failed(MessageError.DeliveryUnknown),
        )

        val timeline = timelineOf(
            viewerId = "me",
            stored = PagedList(items = listOf(storedRow), isLoaded = true),
            outgoing = listOf(disputed),
        )

        assertEquals(listOf("same-client"), timeline.outgoing.map { it.clientId.value })
    }

    @Test
    fun confirmedOwnMlsEchoUsesSessionContentWithoutChangingTheCiphertextRow() {
        val encrypted = Message(
            id = MessageId("message"),
            clientId = ClientMessageId("client"),
            conversationId = ConversationId("conversation"),
            senderId = UserId("me"),
            content = MessageContent.Encrypted("ciphertext", "nonce", "sender-key"),
            sentAt = Instant.parse("2026-11-01T10:00:00Z"),
        )
        val page = PagedList(items = listOf(encrypted), isLoaded = true)
        val assembler = MessageTimelineAssembler(viewerId = "me")
        val remembered = mapOf(
            encrypted.id to ConfirmedMlsEcho(
                transport = "canonical-transport",
                content = MessageContent.Text("local echo"),
            ),
        )

        val displayed = assembler.of(page, emptyList(), remembered)
        val repeated = assembler.of(page, emptyList(), remembered)

        assertEquals(MessageContent.Encrypted("ciphertext", "nonce", "sender-key"), page.items.single().content)
        assertEquals(MessageContent.Text("local echo"), displayed.messages.single().content)
        assertSame(displayed.messages, repeated.messages)
    }

    private fun outgoing(clientId: String, progress: Float) = OutgoingMessage(
        clientId = ClientMessageId(clientId),
        conversationId = ConversationId("conversation"),
        content = MessageContent.Text("pending"),
        createdAt = Instant.parse("2026-11-01T10:01:00Z"),
        status = OutgoingMessageStatus.Uploading(progress),
    )

    private class CountingMessages(private val rows: List<Message>) : AbstractList<Message>() {
        var reads: Int = 0
            private set

        override val size: Int get() = rows.size

        override fun get(index: Int): Message {
            reads++
            return rows[index]
        }
    }
}
