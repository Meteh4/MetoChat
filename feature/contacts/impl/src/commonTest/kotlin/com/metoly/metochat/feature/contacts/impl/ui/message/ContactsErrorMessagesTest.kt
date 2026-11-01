@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.message

import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.feature.contacts.impl.resources.Res
import com.metoly.metochat.feature.contacts.impl.resources.contacts_error_network
import com.metoly.metochat.feature.contacts.impl.resources.contacts_error_session_expired
import com.metoly.metochat.feature.contacts.impl.resources.contacts_error_unknown
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_error_not_friends
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_error_encryption_unavailable
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_error_encryption_pending
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/**
 * ADR 0029 §3: a user who was blocked must not learn it from a refusal in the contacts flows
 * either. Both error families report the block with the ordinary unknown-failure resource.
 */
class ContactsErrorMessagesTest {

    @Test
    fun `a block refusal reads exactly like an unknown failure`() {
        assertEquals(Res.string.contacts_error_unknown, FriendError.Blocked.message())
        assertEquals(FriendError.Unknown.message(), FriendError.Blocked.message())
        assertEquals(Res.string.contacts_error_unknown, ConversationError.Blocked.message())
        assertEquals(ConversationError.Unknown.message(), ConversationError.Blocked.message())
    }

    @Test
    fun `actionable failures keep their own wording`() {
        assertEquals(Res.string.contacts_error_network, FriendError.Network.message())
        assertEquals(Res.string.contacts_error_session_expired, FriendError.SessionExpired.message())
        assertEquals(Res.string.contacts_error_network, ConversationError.Network.message())
        assertEquals(Res.string.create_chat_error_not_friends, ConversationError.NotFriends.message())
        assertEquals(Res.string.create_chat_error_encryption_unavailable,
            ConversationError.EncryptionUnavailable.message())
        assertEquals(Res.string.create_chat_error_encryption_pending,
            ConversationError.EncryptionSetupPending.message())
        assertNotEquals(FriendError.Blocked.message(), FriendError.Network.message())
    }
}
