package com.metoly.metochat.feature.chat.impl.ui.model

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.OutgoingMessage
import com.metoly.metochat.core.model.message.OutgoingMessageStatus
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.ui.time.DateLabel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

class ChatItemsMapperTest {

    private val conversation = ConversationId("conversation")
    private val today = LocalDate(2026, 10, 8)

    private fun message(n: Int, sender: String, at: String) = Message(
        id = MessageId("id-$n"),
        clientId = ClientMessageId("client-$n"),
        conversationId = conversation,
        senderId = UserId(sender),
        content = MessageContent.Text("Message $n"),
        sentAt = Instant.parse(at),
    )

    private fun build(
        messages: List<Message>,
        outgoing: List<OutgoingMessage> = emptyList(),
        hasOlder: Boolean = false,
        peerLastReadAt: Instant? = null,
    ): List<ChatItemUi> = buildChatItems(
        timeline = MessageTimeline(
            viewerId = UserId("me"),
            messages = messages,
            outgoing = outgoing,
            hasOlderMessages = hasOlder,
            isLoaded = true,
        ),
        peerLastReadAt = peerLastReadAt,
        timeZone = TimeZone.UTC,
        today = today,
    )

    @Test
    fun daySeparatorsFollowTheOldestMessageOfEachDay() {
        val items = build(
            listOf(
                message(3, "peer", "2026-10-08T10:00:00Z"),
                message(2, "me", "2026-10-07T22:00:00Z"),
                message(1, "peer", "2026-10-07T21:00:00Z"),
            ),
        )

        assertEquals(
            listOf("peer:client-3", "day:2026-10-08", "me:client-2", "peer:client-1", "day:2026-10-07"),
            items.map { it.key },
        )
        assertEquals(DateLabel.Today, (items[1] as DaySeparatorUi).label)
        assertEquals(DateLabel.Yesterday, (items[4] as DaySeparatorUi).label)
    }

    @Test
    fun oldestDayHasNoSeparatorWhileOlderMessagesCanStillLoad() {
        val items = build(listOf(message(1, "peer", "2026-10-08T10:00:00Z")), hasOlder = true)

        assertEquals(listOf("peer:client-1"), items.map { it.key })
    }

    @Test
    fun messagesOfOneSenderWithinFiveMinutesAreGrouped() {
        val items = build(
            listOf(
                message(4, "peer", "2026-10-08T10:20:00Z"), // 10 minutes later: new group.
                message(3, "peer", "2026-10-08T10:10:00Z"),
                message(2, "peer", "2026-10-08T10:06:00Z"),
                message(1, "me", "2026-10-08T10:05:00Z"),
            ),
        ).filterIsInstance<MessageItemUi>()

        assertEquals(
            listOf(true to true, false to true, true to false, true to true),
            items.map { it.isFirstInGroup to it.isLastInGroup },
        )
    }

    @Test
    fun ownMessagesShowDeliveryState() {
        val outgoing = listOf(
            OutgoingMessage(
                clientId = ClientMessageId("client-9"),
                conversationId = conversation,
                content = MessageContent.Text("Failed"),
                createdAt = Instant.parse("2026-10-08T10:09:00Z"),
                status = OutgoingMessageStatus.Failed(MessageError.Network),
            ),
            OutgoingMessage(
                clientId = ClientMessageId("client-8"),
                conversationId = conversation,
                content = MessageContent.Text("Sending"),
                createdAt = Instant.parse("2026-10-08T10:08:00Z"),
                status = OutgoingMessageStatus.Sending,
            ),
        )
        val items = build(
            messages = listOf(
                message(3, "me", "2026-10-08T10:03:00Z"),
                message(2, "peer", "2026-10-08T10:02:00Z"),
                message(1, "me", "2026-10-08T10:01:00Z"),
            ),
            outgoing = outgoing,
            peerLastReadAt = Instant.parse("2026-10-08T10:02:30Z"),
        ).filterIsInstance<MessageItemUi>()

        assertEquals(
            listOf(MessageStatusUi.Failed, MessageStatusUi.Sending, MessageStatusUi.Sent, null, MessageStatusUi.Seen),
            items.map { it.status },
        )
        assertEquals("10:09", items.first().time)
    }

    @Test
    fun keysAreUniqueEvenWithDuplicatedData() {
        val duplicate = message(1, "peer", "2026-10-08T10:00:00Z")

        val items = build(listOf(duplicate, duplicate))

        assertEquals(items.map { it.key }.toSet().size, items.size)
        assertTrue(items.any { it is DaySeparatorUi })
    }
}
