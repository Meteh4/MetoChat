@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.DocumentAttachment
import com.metoly.metochat.core.model.message.ImageAttachment
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.GroupMembershipEvent
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessagePoll
import com.metoly.metochat.core.model.message.MessagePollOption
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

internal class MlsLocalTranscriptTest {
    private val conversation = "33333333-3333-3333-3333-333333333333"

    private fun message(number: Int, content: MessageContent): Message = Message(
        MessageId("11111111-1111-4111-8111-${number.toString().padStart(12, '0')}"),
        ClientMessageId("22222222-2222-4222-8222-${number.toString().padStart(12, '0')}"),
        ConversationId(conversation), UserId("44444444-4444-4444-4444-444444444444"),
        content, Instant.fromEpochSeconds(1_700_000_000L + number),
    )

    @Test
    fun readableTextAndPollAreChronologicalWithoutCopyingInlinePhotoBytes() {
        val first = message(1, MessageContent.Text("one\nspoofed header"))
        val poll = message(2, MessageContent.Poll(MessagePoll("Where?", false,
            listOf(MessagePollOption("a", "Park", votes = 2)))))
        val photo = message(3, MessageContent.System(GroupMembershipEvent(
            GroupMembershipEvent.Kind.PhotoChanged, "", "", newPhoto = "BASE64-SECRET-NEVER-EXPORT")))
        val text = MlsLocalTranscript.render(conversation, listOf(photo, poll, first))
        assertTrue(text.indexOf("one") < text.indexOf("Poll: Where?"))
        assertTrue(text.indexOf("Poll: Where?") < text.indexOf("Group photo updated"))
        assertTrue("\n  spoofed header" in text)
        assertTrue("Park (2 votes)" in text)
        assertFalse("BASE64-SECRET-NEVER-EXPORT" in text)
    }

    @Test
    fun mediaObjectsExposeOnlyTheirCaptionOrNameNotTheirStorageAddress() {
        val secret = "private/owner/conversation/SECRET-OBJECT-AND-KEY"
        val image = message(1, MessageContent.Image(
            ImageAttachment(MediaSource.Remote(secret)), caption = "holiday caption"))
        val document = message(2, MessageContent.Document(
            DocumentAttachment(MediaSource.Remote(secret), "receipt.pdf")))
        val text = MlsLocalTranscript.render(conversation, listOf(document, image))
        assertTrue("holiday caption" in text)
        assertTrue("receipt.pdf" in text)
        assertFalse(secret in text)
    }

    @Test
    fun unknownOrStillEncryptedContentCannotBecomeAnApparentlyCompleteExport() {
        assertFailsWith<MlsContentRejected> {
            MlsLocalTranscript.render(conversation, listOf(message(1, MessageContent.Unsupported)))
        }
        assertFailsWith<MlsContentRejected> {
            MlsLocalTranscript.render(conversation, listOf(message(1, MessageContent.Reaction(
                MessageId("55555555-5555-4555-8555-555555555555"), "👍"))))
        }
    }

    @Test
    fun oversizedOutputFailsRatherThanReturningATruncatedTranscript() {
        assertFailsWith<MlsLocalTranscript.TooLarge> {
            MlsLocalTranscript.render(conversation, listOf(message(1,
                MessageContent.Text("x".repeat(2_000_001)))))
        }
    }
}
