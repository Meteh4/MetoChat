@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.widget

import com.metoly.metochat.core.data.local.LocalJson
import com.metoly.metochat.core.database.entity.ConversationEntity
import com.metoly.metochat.core.database.entity.MessageEntity
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.widget.WidgetContentKind
import kotlinx.serialization.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WidgetSnapshotMapperTest {

    private val viewer = "me"
    private val peer = "peer-1"

    @Test
    fun buildSnapshotMapsChatsAndIncomingMessages() {
        val draft = buildWidgetDraft(
            viewerId = viewer,
            conversations = listOf(directChat()),
            messages = listOf(textMessage("m1", "Hello from Ada")),
            showPreviews = true,
            nowEpochMillis = 1_700_000_000_000,
        )

        assertTrue(draft.snapshot.signedIn)
        assertEquals(2, draft.snapshot.unreadTotal)
        assertEquals(1, draft.snapshot.chats.size)
        assertEquals("Ada Lovelace", draft.snapshot.chats[0].title)
        assertEquals(2, draft.snapshot.chats[0].unreadCount)
        assertFalse(draft.snapshot.chats[0].isGroup)
        assertEquals("Hello from Ada", draft.snapshot.chats[0].subtitle)

        assertEquals(1, draft.snapshot.messages.size)
        val message = draft.snapshot.messages[0]
        assertEquals("m1", message.messageId)
        assertEquals("Ada Lovelace", message.senderName)
        assertEquals("Hello from Ada", message.text)
        assertEquals(WidgetContentKind.Text, message.contentKind)
        assertEquals("AL", message.senderInitials)
        assertTrue(draft.avatarRefs.any { it is WidgetAvatarRef.Public })
    }

    @Test
    fun previewsOffNeverWritesPlaintextToThePayload() {
        val draft = buildWidgetDraft(
            viewerId = viewer,
            conversations = listOf(directChat()),
            messages = listOf(textMessage("m1", "Secret text")),
            showPreviews = false,
            nowEpochMillis = 1_700_000_000_000,
        )

        assertTrue(draft.snapshot.signedIn)
        assertFalse(draft.snapshot.showPreviews)
        assertNull(draft.snapshot.chats[0].subtitle)
        assertNull(draft.snapshot.messages[0].text)
        assertFalse(draft.toString().contains("Secret text"))
    }

    @Test
    fun deletedMessagesAreDroppedFromTheFeed() {
        val deleted = textMessage(
            id = "m2",
            body = "",
            contentJson = LocalJson.encodeToString(serializer<MessageContent>(), MessageContent.Deleted),
        )
        val draft = buildWidgetDraft(
            viewerId = viewer,
            conversations = listOf(directChat()),
            messages = listOf(deleted, textMessage("m3", "another")),
            showPreviews = true,
            nowEpochMillis = 1_700_000_000_000,
        )

        // The deleted row is dropped; only the real text message remains.
        assertEquals(listOf("m3"), draft.snapshot.messages.map { it.messageId })
    }

    private fun directChat(): ConversationEntity = ConversationEntity(
        id = "c1",
        lastActivityMicros = 1_700_000_000_000_000,
        peerId = peer,
        peerUsername = "ada",
        peerDisplayName = "Ada Lovelace",
        peerAvatarUrl = "https://example.test/avatars/ada.jpg",
        peerLastReadMicros = null,
        unreadCount = 2,
        lastMessageId = "m1",
        lastMessageSenderId = peer,
        lastMessageKind = "Text",
        lastMessageText = "Hello from Ada",
        lastMessageSentMicros = 1_700_000_000_000_000,
        lastMessageAttachmentCount = 0,
        lastMessageFileName = null,
        lastMessageDurationMillis = null,
    )

    private fun textMessage(id: String, body: String, contentJson: String? = null): MessageEntity = MessageEntity(
        id = id,
        conversationId = "c1",
        senderId = peer,
        clientId = "client-$id",
        sentAtMicros = 1_700_000_000_000_000,
        contentJson = contentJson ?: LocalJson.encodeToString(
            serializer<MessageContent>(),
            MessageContent.Text(body),
        ),
    )
}
