package com.metoly.metochat.feature.conversations.impl.ui.model

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.LastMessagePreview
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.ui.time.DateLabel
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class ConversationItemUiMapperTest {

    private val jane = UserProfile(id = UserId("jane"), username = "jane", displayName = "Jane Doe")
    private val today = LocalDate(2026, 10, 8)

    private fun preview(lastMessage: LastMessagePreview? = null, unreadCount: Int = 0) = ConversationPreview(
        id = ConversationId("conversation"),
        peer = jane,
        lastActivityAt = Instant.parse("2026-10-07T09:00:00Z"),
        lastMessage = lastMessage,
        unreadCount = unreadCount,
    )

    private fun lastMessage(sender: UserId, text: String = "Hi") = LastMessagePreview(
        id = MessageId("message"),
        senderId = sender,
        text = text,
        sentAt = Instant.parse("2026-10-08T14:05:00Z"),
    )

    private fun ConversationPreview.map(online: Set<UserId> = emptySet()) = toItemUi(online, TimeZone.UTC, today)

    @Test
    fun conversationWithoutMessagesShowsWhenItStarted() {
        val item = preview().map(online = setOf(jane.id))

        assertEquals("@jane", item.nickname)
        assertTrue(item.isOnline)
        assertNull(item.lastMessage)
        assertNull(item.unreadBadge)
        assertEquals(DateLabel.Yesterday, item.timestamp)
    }

    @Test
    fun lastMessageIsShownOnOneLineWithItsTime() {
        val item = preview(lastMessage(jane.id, text = "Line one\n\n  line two")).map()

        assertEquals("Line one line two", item.lastMessage)
        assertFalse(item.isLastMessageMine)
        assertEquals(DateLabel.Text("14:05"), item.timestamp)
    }

    @Test
    fun ownLastMessageIsMarked() {
        assertTrue(preview(lastMessage(UserId("me"))).map().isLastMessageMine)
    }

    @Test
    fun unreadCountIsCapped() {
        assertEquals("7", preview(unreadCount = 7).map().unreadBadge)
        assertEquals("99+", preview(unreadCount = 100).map().unreadBadge)
    }
}
