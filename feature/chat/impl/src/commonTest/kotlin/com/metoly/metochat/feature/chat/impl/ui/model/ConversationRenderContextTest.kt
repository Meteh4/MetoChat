@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.model

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationParticipant
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.ConversationRole
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class ConversationRenderContextTest {

    private fun participant(id: String, username: String, displayName: String? = null) =
        ConversationParticipant(
            profile = UserProfile(
                id = UserId(id),
                username = username,
                displayName = displayName,
                avatarUrl = "https://example.invalid/$id.png",
            ),
            role = ConversationRole.Member,
        )

    private fun preview(
        kind: ConversationKind,
        participants: List<ConversationParticipant> = emptyList(),
        peer: UserProfile? = null,
    ) = ConversationPreview(
        id = ConversationId("chat"),
        peer = peer,
        lastActivityAt = kotlin.time.Instant.parse("2026-11-07T12:00:00Z"),
        peerLastReadAt = kotlin.time.Instant.parse("2026-11-07T11:00:00Z"),
        kind = kind,
        title = "Conversation",
        participants = participants,
    )

    @Test
    fun groupContextMatchesExistingSenderMentionAndMemberData() {
        val participants = listOf(
            participant("u1", "alice", "Alex"),
            participant("u2", "alex", "Alex"),
            participant("u3", "sam"),
        )
        val conversation = preview(ConversationKind.Group, participants)

        val result = conversation.toConversationRenderContext()

        assertEquals(conversation.toGroupMemberNames(), result.senderNames)
        assertEquals(conversation.toMentionNames(), result.mentionNames)
        assertSame(participants, result.members)
        assertEquals(null to conversation.peerLastReadAt, result.peerState)
    }

    @Test
    fun directContextKeepsPeerCursorButHasNoGroupMentionMembers() {
        val peer = UserProfile(id = UserId("peer"), username = "peer")
        val conversation = preview(ConversationKind.Direct, peer = peer)

        val result = conversation.toConversationRenderContext()

        assertEquals(peer.id to conversation.peerLastReadAt, result.peerState)
        assertEquals(emptyMap(), result.senderNames)
        assertEquals(emptyMap(), result.mentionNames)
        assertEquals(emptyList(), result.members)
    }

    @Test
    fun emptyGroupProducesEmptyNameMapsAndReusesItsParticipantList() {
        val participants = emptyList<ConversationParticipant>()
        val conversation = preview(ConversationKind.Group, participants)

        val result = conversation.toConversationRenderContext()

        assertEquals(emptyMap(), result.senderNames)
        assertEquals(emptyMap(), result.mentionNames)
        assertSame(participants, result.members)
    }
}
