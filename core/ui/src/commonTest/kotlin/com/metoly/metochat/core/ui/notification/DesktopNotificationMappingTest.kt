@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.notification

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.notification.InAppNotification
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.time.Instant

/**
 * The identity and the link of a native desktop notification (ADR 0042 §4, R-NOTIF-3).
 *
 * The wording is produced from compose resources and therefore cannot be asserted here; what this
 * covers is everything around it — that two messages with the same words stay two notifications, and
 * that a click opens exactly the deep link a push would carry.
 */
class DesktopNotificationMappingTest {

    private val conversationId = ConversationId("conversation-1")
    private val now: Instant = Instant.parse("2026-10-22T12:00:00Z")

    @Test
    fun aChatDeepLinkIsTheOneAPushCarries() {
        assertEquals("metochat://chat/conversation-1", conversationId.toChatDeepLink())
        assertEquals(CHAT_DEEP_LINK_PREFIX, "metochat://chat/")
    }

    @Test
    fun theNotificationCarriesTheLinkAndTheConversation() {
        val notification = announcement(id = "m1").toDesktopNotification(copy = copy, deepLink = conversationId.toChatDeepLink())

        assertEquals("metochat://chat/conversation-1", notification.deepLink)
        assertEquals("conversation-1", notification.conversationId)
        assertEquals("Ada Lovelace", notification.title)
        assertEquals("Hello", notification.body)
    }

    @Test
    fun twoMessagesWithTheSameWordsAreTwoNotifications() {
        // The shell keys its effect on this id: sharing it would drop the second announcement.
        val first = announcement(id = "m1").toDesktopNotification(copy = copy, deepLink = conversationId.toChatDeepLink())
        val second = announcement(id = "m2").toDesktopNotification(copy = copy, deepLink = conversationId.toChatDeepLink())

        assertNotEquals(first.id, second.id)
        assertNotEquals(first, second)
    }

    @Test
    fun theIdIsTheAnnouncedMessage() {
        assertEquals("m42", announcement(id = "m42").toDesktopNotification(copy = copy, deepLink = conversationId.toChatDeepLink()).id)
    }

    private fun announcement(id: String): InAppNotification = InAppNotification(
        id = id,
        conversationId = conversationId,
        sender = null,
        isGroup = false,
        kind = MessageKind.Text,
        text = "Hello",
        receivedAt = now,
    )

    private val copy = MetoNotificationCopy(title = "Ada Lovelace", body = "Hello")
}
