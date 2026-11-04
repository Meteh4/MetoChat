@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.groups.impl.ui

import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.group.GroupError
import com.metoly.metochat.feature.groups.impl.resources.Res
import com.metoly.metochat.feature.groups.impl.resources.groups_error_friends
import com.metoly.metochat.feature.groups.impl.resources.groups_error_mute_unknown
import com.metoly.metochat.feature.groups.impl.resources.groups_error_encryption_unavailable
import com.metoly.metochat.feature.groups.impl.resources.groups_error_awaiting_encryption
import com.metoly.metochat.feature.groups.impl.resources.groups_error_creation_pending
import com.metoly.metochat.feature.groups.impl.resources.groups_error_recipient_packages_unavailable
import com.metoly.metochat.feature.groups.impl.resources.groups_error_verification_required
import com.metoly.metochat.feature.groups.impl.resources.groups_error_confirmation_unknown
import com.metoly.metochat.feature.groups.impl.resources.groups_error_network
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * ADR 0029 §3: the group surfaces were already generic before the amendment. These guard them so
 * a future edit cannot turn a `Blocked` branch into a block-specific sentence.
 */
class GroupErrorMessagesTest {

    @Test
    fun `a block while managing friends reads like an unknown failure`() {
        assertEquals(Res.string.groups_error_friends, FriendError.Blocked.groupsMessage())
        assertEquals(FriendError.Unknown.groupsMessage(), FriendError.Blocked.groupsMessage())
    }

    @Test
    fun `a group metadata refusal explains encrypted creation is not ready`() {
        assertEquals(Res.string.groups_error_encryption_unavailable,
            GroupError.EncryptionUnavailable.message())
    }

    @Test
    fun `an MLS member change awaiting device receipts is not a network error or success`() {
        assertEquals(Res.string.groups_error_awaiting_encryption,
            GroupError.AwaitingEncryption.message())
        assertEquals(Res.string.groups_error_network, GroupError.Network.message())
    }

    @Test
    fun `a pending new group explains automatic setup without disguising a later pending Commit`() {
        val id = ConversationId("test-group")
        assertEquals(Res.string.groups_error_creation_pending,
            GroupError.CreationPending(id, GroupError.AwaitingEncryption).message())
        assertEquals(Res.string.groups_error_confirmation_unknown,
            GroupError.CreationPending(id, GroupError.ConfirmationUnknown).message())
        assertEquals(Res.string.groups_error_awaiting_encryption, GroupError.AwaitingEncryption.message())
    }

    @Test
    fun `a missing recipient package is not presented as an already confirmed group change`() {
        assertEquals(Res.string.groups_error_recipient_packages_unavailable,
            GroupError.RecipientPackagesUnavailable.message())
    }

    @Test
    fun `a group title change reports pending encryption without requesting device codes`() {
        assertEquals(Res.string.groups_error_verification_required,
            GroupError.VerificationRequired.message())
        assertEquals(Res.string.groups_error_confirmation_unknown,
            GroupError.ConfirmationUnknown.message())
    }

    @Test
    fun `a block while muting a group reads like an unknown failure`() {
        assertEquals(Res.string.groups_error_mute_unknown, ConversationError.Blocked.muteMessage())
        assertEquals(ConversationError.Unknown.muteMessage(), ConversationError.Blocked.muteMessage())
    }
}
