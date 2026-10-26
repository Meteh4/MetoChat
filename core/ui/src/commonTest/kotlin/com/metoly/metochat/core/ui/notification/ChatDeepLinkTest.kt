@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.notification

import com.metoly.metochat.core.model.widget.WidgetContract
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

    @Test
    fun theBuilderIsTheSingleSourceSharedWithTheNativeWidgets() {
        // Y2: core:ui, androidApp and the Swift extension must never drift apart on the URL shape.
        assertEquals(WidgetContract.CHAT_DEEP_LINK_PREFIX, CHAT_DEEP_LINK_PREFIX)
        assertEquals(
            "${WidgetContract.CHAT_DEEP_LINK_PREFIX}c1?${WidgetContract.MESSAGE_PARAM}=m1",
            chatMessageDeepLink("c1", "m1"),
        )
    }
}
