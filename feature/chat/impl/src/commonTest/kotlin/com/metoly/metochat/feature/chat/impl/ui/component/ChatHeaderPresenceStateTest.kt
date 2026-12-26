@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationParticipant
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.ConversationRole
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.ui.time.PresenceStatusLabel
import com.metoly.metochat.feature.chat.impl.ui.model.onlineMemberCount
import com.metoly.metochat.feature.chat.impl.ui.model.relevantOnlineUserIds
import com.metoly.metochat.feature.chat.impl.ui.model.toChatHeaderUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class ChatHeaderPresenceStateTest {

    private val me = UserProfile(id = UserId("me"), username = "me", displayName = "Me")
    private val alice = UserProfile(id = UserId("alice"), username = "alice", displayName = "Alice")
    private val bob = UserProfile(id = UserId("bob"), username = "bob", displayName = "Bob")

    @Test
    fun `group header excludes viewer from onlineMemberCount and updates subtitle states cleanly`() {
        val group = ConversationPreview(
            id = ConversationId("group-1"),
            kind = ConversationKind.Group,
            peer = null,
            lastActivityAt = Instant.fromEpochSeconds(0),
            title = "Design Team",
            participants = listOf(
                ConversationParticipant(profile = me, role = ConversationRole.Admin),
                ConversationParticipant(profile = alice, role = ConversationRole.Admin),
                ConversationParticipant(profile = bob, role = ConversationRole.Member),
            ),
        )

        // The projection narrows presence to this group's members; it does not remove the viewer.
        // The viewer is dropped by the predicate that turns these ids into a count, which is what the
        // assertions below measure — an intersection here would silently under-report every other
        // consumer of the same set.
        assertEquals(
            setOf(me.id, alice.id, bob.id),
            group.relevantOnlineUserIds(setOf(me.id, alice.id, bob.id, UserId("outsider"))),
        )

        // Only self is online -> onlineMemberCount is 0 -> "3 members".
        val noneOtherOnline = group.toChatHeaderUi(onlineUserIds = setOf(me.id), viewerId = me.id)!!
        assertEquals(group.id.value, noneOtherOnline.groupId)
        assertEquals(0, noneOtherOnline.onlineMemberCount)
        assertEquals(
            GroupSubtitleState.MembersOnly(memberCount = 3),
            resolveGroupSubtitleState(peer = noneOtherOnline, isPeerTyping = false),
        )

        // Alice and Bob are online -> onlineMemberCount is 2 -> "3 members · 2 online".
        val onlineUserIds = setOf(me.id, alice.id, bob.id)
        val twoOnline = group.toChatHeaderUi(
            onlineUserIds = onlineUserIds,
            viewerId = me.id,
        )!!
        assertEquals(2, group.onlineMemberCount(onlineUserIds, me.id))
        assertEquals(2, twoOnline.onlineMemberCount)
        assertEquals(
            GroupSubtitleState.MembersWithOnline(memberCount = 3, onlineCount = 2),
            resolveGroupSubtitleState(peer = twoOnline, isPeerTyping = false),
        )

        // Typing overrides online count cleanly until typing stops.
        assertEquals(
            GroupSubtitleState.Typing,
            resolveGroupSubtitleState(peer = twoOnline, isPeerTyping = true),
        )
    }

    @Test
    fun `direct peer presence is excluded from the group-member projection`() {
        val direct = ConversationPreview(
            id = ConversationId("direct-1"),
            peer = alice,
            lastActivityAt = Instant.fromEpochSeconds(0),
        )

        assertEquals(emptySet(), direct.relevantOnlineUserIds(setOf(alice.id)))
    }

    @Test
    fun `direct peer header prioritizes typing over presence and falls back to handle when hidden`() {
        assertEquals(
            PeerStatusState.Typing,
            resolvePeerStatusState(
                isPeerOnline = true,
                peerPresenceStatus = PresenceStatusLabel.Online,
                isPeerTyping = true,
            ),
        )
        assertEquals(
            PeerStatusState.ActivePresence(PresenceStatusLabel.MinutesAgo(5)),
            resolvePeerStatusState(
                isPeerOnline = false,
                peerPresenceStatus = PresenceStatusLabel.MinutesAgo(5),
                isPeerTyping = false,
            ),
        )
        assertEquals(
            PeerStatusState.HandleFallback,
            resolvePeerStatusState(
                isPeerOnline = false,
                peerPresenceStatus = null,
                isPeerTyping = false,
            ),
        )
    }
}
