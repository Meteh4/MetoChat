@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.notification

import kotlin.test.Test
import kotlin.test.assertEquals

class ChatDeepLinkTest {

    @Test
    fun widgetMessageLinkCarriesTheConversationAndTheMessage() {
        // ADR 0049 §5: what a home-screen widget puts behind a tap.
        assertEquals(
            "metochat://chat/conversation-42?message=message-7",
            chatMessageDeepLink("conversation-42", "message-7"),
        )
    }

    @Test
    fun ordinaryChatLinkHasNoQuery() {
        val id = com.metoly.metochat.core.model.conversation.ConversationId("conversation-42")
        assertEquals("metochat://chat/conversation-42", id.toChatDeepLink())
        assertEquals("metochat://chat/", CHAT_DEEP_LINK_PREFIX)
    }
}
