@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.common

import com.metoly.metochat.core.data.conversation.toConversationError
import com.metoly.metochat.core.data.friend.toFriendError
import com.metoly.metochat.core.data.message.toMessageError
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.message.MessageError
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * ADR 0029 §3: `MC017` still becomes a typed `Blocked` error (written to a `Blocked` Kermit line by
 * [logBlockedRefusal]), while the UI collapses it to a generic failure. These guard the reason that
 * diagnostics depend on, and that no other code is misreported as a block.
 */
class BlockedRefusalMapperTest {

    @Test
    fun `MC017 keeps the typed Blocked reason for messages conversations and friendships`() {
        val blocked = RemoteFailure.Domain(RemoteErrorCodes.USER_BLOCKED)
        assertEquals(MessageError.Blocked, blocked.toMessageError())
        assertEquals(ConversationError.Blocked, blocked.toConversationError())
        assertEquals(FriendError.Blocked, blocked.toFriendError())
    }

    @Test
    fun `other domain codes never become a block`() {
        val unexpected = RemoteFailure.Domain(RemoteErrorCodes.INVALID_MESSAGE)
        assertEquals(MessageError.Unknown, unexpected.toMessageError())
        assertEquals(ConversationError.Unknown, unexpected.toConversationError())
        assertEquals(FriendError.Unknown, unexpected.toFriendError())
    }

    @Test
    fun `actionable infrastructure failures keep their own reason`() {
        assertEquals(MessageError.Network, RemoteFailure.Network.toMessageError())
        assertEquals(MessageError.SessionExpired, RemoteFailure.SessionExpired.toMessageError())
        assertEquals(ConversationError.Network, RemoteFailure.Network.toConversationError())
        assertEquals(ConversationError.SessionExpired, RemoteFailure.SessionExpired.toConversationError())
        assertEquals(FriendError.Network, RemoteFailure.Network.toFriendError())
        assertEquals(FriendError.SessionExpired, RemoteFailure.SessionExpired.toFriendError())
    }
}
