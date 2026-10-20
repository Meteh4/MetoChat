@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.GroupMembershipEvent
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class MessageActionPolicyTest {

    private val me = UserId("me")
    private val sentAt = Instant.parse("2026-10-09T12:00:00Z")

    private fun message(content: MessageContent = MessageContent.Text("Hi"), sender: UserId = me) = Message(
        id = MessageId("id"),
        clientId = ClientMessageId("client"),
        conversationId = ConversationId("conversation"),
        senderId = sender,
        content = content,
        sentAt = sentAt,
    )

    @Test
    fun onlyTheSenderEditsAndOnlyWithinTheWindow() {
        assertTrue(MessageActionPolicy.canEdit(message(), me, sentAt + 14.minutes))
        assertFalse(MessageActionPolicy.canEdit(message(), me, sentAt + MessageActionPolicy.EDIT_WINDOW))
        assertFalse(MessageActionPolicy.canEdit(message(sender = UserId("jane")), me, sentAt))
    }

    @Test
    fun locationsAndDeletedMessagesCannotBeEdited() {
        assertFalse(MessageActionPolicy.canEdit(message(MessageContent.Location(GeoPoint(41.0, 36.0))), me, sentAt))
        assertFalse(MessageActionPolicy.canEdit(message(MessageContent.Deleted), me, sentAt))
    }

    @Test
    fun deletingForEveryoneHasALongerWindow() {
        assertTrue(MessageActionPolicy.canDeleteForEveryone(message(), me, sentAt + 47.hours))
        assertFalse(MessageActionPolicy.canDeleteForEveryone(message(), me, sentAt + 48.hours))
        assertFalse(MessageActionPolicy.canDeleteForEveryone(message(sender = UserId("jane")), me, sentAt))
    }

    @Test
    fun deletedMessagesOfferNothingButDeletingForMe() {
        val deleted = message(MessageContent.Deleted)
        assertFalse(MessageActionPolicy.canReply(deleted))
        assertFalse(MessageActionPolicy.canReact(deleted))
        assertFalse(MessageActionPolicy.canDeleteForEveryone(deleted, me, sentAt))
        assertNull(MessageActionPolicy.copyableText(deleted))
    }

    @Test
    fun groupMembershipEventsCannotBeActedOnAsMessages() {
        val event = message(
            MessageContent.System(
                GroupMembershipEvent(
                    kind = GroupMembershipEvent.Kind.MemberAdded,
                    actorName = "Alex",
                    memberName = "Sana",
                ),
            ),
        )

        assertFalse(MessageActionPolicy.canReply(event))
        assertFalse(MessageActionPolicy.canReact(event))
        assertFalse(MessageActionPolicy.canEdit(event, me, sentAt))
        assertFalse(MessageActionPolicy.canDeleteForEveryone(event, me, sentAt))
        assertNull(MessageActionPolicy.copyableText(event))
    }

    @Test
    fun copyTakesTheTextOrCaption() {
        assertEquals("Hi", MessageActionPolicy.copyableText(message()))
        assertEquals("Hi", MessageActionPolicy.editableText(message()))
    }

    @Test
    fun forwardingMirrorsActiveCheck() {
        assertTrue(MessageActionPolicy.canForward(message()))
        assertTrue(MessageActionPolicy.canForward(message(MessageContent.Location(GeoPoint(41.0, 36.0)))))
        assertFalse(MessageActionPolicy.canForward(message(MessageContent.Deleted)))
        assertFalse(
            MessageActionPolicy.canForward(
                message(
                    MessageContent.System(
                        GroupMembershipEvent(
                            kind = GroupMembershipEvent.Kind.MemberAdded,
                            actorName = "Alex",
                            memberName = "Sana",
                        ),
                    ),
                ),
            ),
        )
    }
}
