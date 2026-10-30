package com.metoly.metochat.feature.groups.impl.ui

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationParticipant
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.ConversationRole
import com.metoly.metochat.core.model.conversation.LastMessagePreview
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class GroupRowMapperTest {
    private val now = Instant.parse("2026-10-08T14:05:00Z")
    private val sender = UserProfile(UserId("sender"), "jane", displayName = "Jane", avatarUrl = "https://example.com/avatar.jpg")
    private val message = LastMessagePreview(MessageId("message"), sender.id, MessageKind.Text, "Hello", now)
    private val group = ConversationPreview(
        id = ConversationId("group"), peer = null, lastActivityAt = now,
        kind = ConversationKind.Group, title = "Friends", lastMessage = message,
        participants = listOf(ConversationParticipant(sender, ConversationRole.Member)),
    )

    @Test
    fun mapsSenderAndMessage() {
        val row = group.toGroupRowUi(UserId("viewer"), now)
        assertEquals("Jane", row.senderName)
        assertEquals(sender.avatarUrl, row.senderAvatarUrl)
        assertEquals(message, row.lastMessage)
        assertFalse(row.isLastMessageMine)
    }

    @Test
    fun ownMessageAndMissingSenderAreHandled() {
        assertTrue(group.toGroupRowUi(sender.id, now).isLastMessageMine)
        val unknown = group.copy(participants = emptyList()).toGroupRowUi(null, now)
        assertNull(unknown.senderName)
        assertNull(unknown.senderAvatarUrl)
        assertFalse(unknown.isLastMessageMine)
        assertNull(group.copy(lastMessage = null).toGroupRowUi(null, now).lastMessage)
    }

    @Test
    fun blankDisplayNameFallsBackToHandle() {
        val participant = ConversationParticipant(sender.copy(displayName = " "), ConversationRole.Member)
        assertEquals("@jane", group.copy(participants = listOf(participant)).toGroupRowUi(null, now).senderName)
    }
}
