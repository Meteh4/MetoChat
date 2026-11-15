@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.common

import com.metoly.metochat.core.data.conversation.toConversationError
import com.metoly.metochat.core.data.friend.toFriendError
import com.metoly.metochat.core.data.message.DeliveryUnknownException
import com.metoly.metochat.core.data.message.toMessageError
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.message.MessageError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * ADR 0029 §3: `MC017` still becomes a typed `Blocked` error (written to a `Blocked` Kermit line by
 * [logBlockedRefusal] at the `Throwable`-to-domain boundary), while the UI collapses it to a generic
 * failure. These guard the reason diagnostics depend on, the wording of that log line, and the fact
 * that no other code is misreported as a block.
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
    fun `MC032 becomes the typed attachment refusal, not a generic failure`() {
        // P06-010: the commit boundary refuses a message whose attachment cannot be published. The
        // sender has an action (nothing was sent; a held path needs a fresh reservation), so this must
        // not collapse into `Unknown` — and it must not be mistaken for a block either.
        val refused = RemoteFailure.Domain(RemoteErrorCodes.ATTACHMENT_NOT_COMMITTABLE)
        assertEquals(MessageError.AttachmentNotReady, refused.toMessageError())
        assertNotEquals(MessageError.Unknown, refused.toMessageError())
        assertNotEquals(MessageError.Blocked, refused.toMessageError())
    }

    @Test
    fun `the attachment refusal is distinct from every other message error code`() {
        // A code that aliases another diagnosis would hide the one case the server is telling us about.
        val codes = listOf(
            RemoteErrorCodes.INVALID_MESSAGE,
            RemoteErrorCodes.MESSAGE_NOT_FOUND,
            RemoteErrorCodes.MESSAGE_ACTION_NOT_ALLOWED,
            RemoteErrorCodes.ATTACHMENT_MISSING,
        )
        for (code in codes) {
            assertNotEquals(
                MessageError.AttachmentNotReady,
                RemoteFailure.Domain(code).toMessageError(),
                "MC032 must not share a meaning with $code",
            )
        }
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

    @Test
    fun `an uncertain MLS response becomes DeliveryUnknown rather than Network`() {
        assertEquals(
            MessageError.DeliveryUnknown,
            DeliveryUnknownException(IllegalStateException("response not observed")).toMessageError(),
        )
    }

    @Test
    fun `the diagnostic line names Blocked and MC017 but carries no personal data`() {
        for (action in BlockedAction.entries) {
            val line = action.diagnosticMessage()
            assertTrue("Blocked" in line, "$action must record the reason")
            assertTrue(RemoteErrorCodes.USER_BLOCKED in line, "$action must record the SQLSTATE")
            assertTrue(action.label in line, "$action must name the refused operation")
            assertTrue(line.none { it == '@' || it == '\n' }, "$action must stay a single PII-free line")
        }
    }

    @Test
    fun `each refused operation has its own diagnostic label`() {
        val lines = BlockedAction.entries.map { it.diagnosticMessage() }.toSet()
        assertEquals(BlockedAction.entries.size, lines.size)
    }
}
