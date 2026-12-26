@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.message.ReplyPreview
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.message.dto.MessageDto
import com.metoly.metochat.core.network.message.dto.MessageKindDto
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

class MessageSendConfirmationTest {

    private val row = MessageDto(
        id = "row-1",
        conversationId = "conversation-1",
        senderId = "account-1",
        clientId = "client-1",
        kind = MessageKindDto.TEXT,
        body = "hello",
        createdAt = Instant.fromEpochSeconds(1),
    )

    private fun confirms(response: MessageDto, delivery: Delivery): Boolean = response.confirmsDelivery(
        conversationId = "conversation-1",
        senderId = "account-1",
        clientMessageId = "client-1",
        kind = MessageKindDto.TEXT,
        delivery = delivery,
    )

    @Test
    fun matchingConversationSenderClientKindAndQuoteConfirm() {
        val delivery = Delivery(draft = MessageDraft.Text("hello"))

        assertTrue(confirms(row, delivery))
    }

    @Test
    fun aDifferentConversationSenderClientOrKindDoesNotConfirm() {
        val delivery = Delivery(draft = MessageDraft.Text("hello"))

        assertFalse(confirms(row.copy(clientId = "another-message"), delivery))
        assertFalse(confirms(row.copy(conversationId = "another-chat"), delivery))
        assertFalse(confirms(row.copy(senderId = "another-account"), delivery))
        assertFalse(confirms(row.copy(kind = MessageKindDto.IMAGE), delivery))
    }

    @Test
    fun confirmationRequiresTheDurableReplyTarget() {
        val quote = ReplyPreview(MessageId("quoted-id"), UserId("other-account"), MessageKind.Text, "Question?")
        val delivery = Delivery(draft = MessageDraft.Text("answer"), replyTo = quote)
        val matching = row.copy(replyToId = quote.messageId.value)

        assertTrue(confirms(matching, delivery))
        assertFalse(confirms(row.copy(replyToId = null), delivery))
        assertFalse(confirms(matching.copy(replyToId = "another-quoted-id"), delivery))
        assertFalse(confirms(matching, delivery.copy(replyTo = null)))
    }
}
