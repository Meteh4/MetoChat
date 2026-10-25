@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_error_network
import com.metoly.metochat.feature.chat.impl.resources.chat_error_unknown
import com.metoly.metochat.feature.chat.impl.ui.contact.conversationErrorResource
import com.metoly.metochat.feature.chat.impl.ui.contact.friendErrorResource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/**
 * ADR 0029 §3 — the single "no block oracle" guard for every chat surface. Each user-facing error
 * family must resolve `Blocked` to the very same resource as `Unknown`; a new surface or a new
 * dedicated string would fail one of these assertions in `commonTest` on every target.
 */
class PrivacyErrorCopyTest {

    @Test
    fun `message errors report a block as a generic failure`() {
        assertEquals(Res.string.chat_error_unknown, MessageError.Blocked.textResource())
        assertEquals(MessageError.Unknown.textResource(), MessageError.Blocked.textResource())
    }

    @Test
    fun `chat screen and forward picker report a block as a generic failure`() {
        assertEquals(Res.string.chat_error_unknown, ConversationError.Blocked.chatErrorResource())
        assertEquals(ConversationError.Unknown.chatErrorResource(), ConversationError.Blocked.chatErrorResource())
        assertEquals(ConversationError.NotFriends.chatErrorResource(), ConversationError.Blocked.chatErrorResource())
    }

    @Test
    fun `contact info reports a block as a generic failure for both error families`() {
        assertEquals(Res.string.chat_error_unknown, FriendError.Blocked.friendErrorResource())
        assertEquals(FriendError.Unknown.friendErrorResource(), FriendError.Blocked.friendErrorResource())
        assertEquals(Res.string.chat_error_unknown, ConversationError.Blocked.conversationErrorResource())
        assertEquals(
            ConversationError.Unknown.conversationErrorResource(),
            ConversationError.Blocked.conversationErrorResource(),
        )
    }

    @Test
    fun `actionable failures keep their own wording`() {
        assertEquals(Res.string.chat_error_network, MessageError.Network.textResource())
        assertEquals(Res.string.chat_error_network, ConversationError.Network.chatErrorResource())
        assertEquals(Res.string.chat_error_network, FriendError.Network.friendErrorResource())
        assertNotEquals(MessageError.Network.textResource(), MessageError.Blocked.textResource())
        assertNotEquals(ConversationError.Network.chatErrorResource(), ConversationError.Blocked.chatErrorResource())
    }
}
