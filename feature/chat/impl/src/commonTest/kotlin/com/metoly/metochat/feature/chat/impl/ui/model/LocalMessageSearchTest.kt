@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.model

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class LocalMessageSearchTest {
    @Test
    fun `returns matching opened messages newest first`() {
        val older = message(1, "Meet at the park")
        val newer = message(2, "Park gate at five")
        val other = message(3, "At home")

        val results = LocalMessageSearch.search(listOf(older, other, newer), "park")

        assertEquals(listOf(newer.id, older.id), results.map { it.id })
    }

    @Test
    fun `a blank query has no matches and sealed rows are not searched`() {
        val opened = message(1, "secret plan")
        val sealed = message(2, "ignored").copy(content = MessageContent.Encrypted("secret", "nonce", "key"))
        val deleted = message(3, "secret plan").copy(content = MessageContent.Deleted)

        assertTrue(LocalMessageSearch.search(listOf(opened, sealed, deleted), "   ").isEmpty())
        assertEquals(listOf(opened.id), LocalMessageSearch.search(listOf(opened, sealed, deleted), "secret").map { it.id })
    }

    @Test
    fun `ties in send time are ordered by message id descending`() {
        val first = message(1, "same time").copy(sentAt = Instant.parse("2026-10-29T10:00:00Z"))
        val second = message(2, "same time").copy(sentAt = Instant.parse("2026-10-29T10:00:00Z"))

        assertEquals(listOf(second.id, first.id), LocalMessageSearch.search(listOf(first, second), "same").map { it.id })
    }

    private fun message(n: Int, body: String) = Message(
        id = MessageId("id-$n"),
        clientId = ClientMessageId("client-$n"),
        conversationId = ConversationId("conversation-1"),
        senderId = UserId("peer"),
        content = MessageContent.Text(body),
        sentAt = Instant.fromEpochSeconds(n.toLong()),
    )
}
