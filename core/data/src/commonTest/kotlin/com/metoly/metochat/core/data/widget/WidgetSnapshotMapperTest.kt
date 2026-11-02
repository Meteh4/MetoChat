@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.widget

import com.metoly.metochat.core.data.local.LocalJson
import com.metoly.metochat.core.database.entity.ConversationEntity
import com.metoly.metochat.core.database.entity.MessageEntity
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.widget.WidgetContentKind
import com.metoly.metochat.core.model.widget.WidgetContract
import com.metoly.metochat.core.model.widget.WidgetSnapshot
import kotlinx.serialization.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WidgetSnapshotMapperTest {

    private val viewer = "me"
    private val peer = "peer-1"
    private val now = 1_700_000_000_000L

    @Test
    fun buildSnapshotMapsChatsAndIncomingMessages() {
        val draft = draft(
            conversations = listOf(directChat()),
            messages = listOf(textMessage("m1", "Hello from Ada")),
            showPreviews = true,
            darkTheme = true,
        )

        assertTrue(draft.snapshot.signedIn)
        assertEquals(true, draft.snapshot.darkTheme)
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
        val draft = draft(
            conversations = listOf(directChat()),
            messages = listOf(textMessage("m1", "Secret text")),
            showPreviews = false,
        )

        assertTrue(draft.snapshot.signedIn)
        assertFalse(draft.snapshot.showPreviews)
        assertNull(draft.snapshot.chats[0].subtitle)
        assertNull(draft.snapshot.messages[0].text)
        assertFalse(WidgetSnapshotJson.encodeToString(WidgetSnapshot.serializer(), draft.snapshot).contains("Secret text"))
    }

    @Test
    fun encryptedChatPreviewsNeverCopyAnUntrustedRoomBodyIntoTheWidget() {
        val draft = draft(
            conversations = listOf(directChat().copy(
                lastMessageIsEncrypted = true,
                lastMessageText = "stale or injected plaintext",
                lastMessageCiphertext = "unopenable-ciphertext",
            )),
            messages = emptyList(),
            showPreviews = true,
        )

        assertNull(draft.snapshot.chats.single().subtitle)
        assertFalse(WidgetSnapshotJson.encodeToString(WidgetSnapshot.serializer(), draft.snapshot)
            .contains("stale or injected plaintext"))
    }

    @Test
    fun nativeHistoryProducesGenericWidgetRowsWithoutCopyingLegacyOrMlsPlaintext() {
        val native = MlsWidgetMessage("native-1", "c1", peer, now)
        val history = MlsWidgetHistory("c1", native, listOf(native))
        val draft = draft(
            conversations = listOf(directChat().copy(lastMessageText = "stale legacy secret")),
            messages = listOf(textMessage("m1", "stale legacy secret")),
            showPreviews = true,
            nativeHistories = listOf(history),
        )
        assertNull(draft.snapshot.chats.single().subtitle)
        assertEquals(WidgetContentKind.Encrypted, draft.snapshot.chats.single().subtitleKind)
        assertEquals("native-1", draft.snapshot.messages.single().messageId)
        assertEquals(WidgetContentKind.Encrypted, draft.snapshot.messages.single().contentKind)
        assertNull(draft.snapshot.messages.single().text)
        assertEquals(2, draft.snapshot.unreadTotal)
        val json = WidgetSnapshotJson.encodeToString(WidgetSnapshot.serializer(), draft.snapshot)
        assertFalse("stale legacy secret" in json)
    }

    @Test
    fun protectedGroupWithoutLocalWelcomeCannotLeakCachedTitlePhotoOrRoomMessage() {
        val group = directChat().copy(
            kind = "group", title = "Old cleartext group name",
            groupPhotoPath = "groups/secret-old-photo.jpg", lastMessageText = "old group body",
        )
        val draft = draft(
            conversations = listOf(group),
            messages = listOf(textMessage("legacy", "old group body")),
            showPreviews = true,
            nativeHistories = listOf(MlsWidgetHistory("c1", newest = null, incoming = emptyList())),
        )
        val json = WidgetSnapshotJson.encodeToString(WidgetSnapshot.serializer(), draft.snapshot)
        assertEquals("Group", draft.snapshot.chats.single().title)
        assertNull(draft.snapshot.chats.single().avatarFileName)
        assertTrue(draft.snapshot.messages.isEmpty())
        assertTrue(draft.avatarRefs.isEmpty())
        assertFalse("Old cleartext group name" in json)
        assertFalse("old group body" in json)
        assertFalse("secret-old-photo" in json)
    }

    @Test
    fun temporarilyLockedNativeVaultNeverFallsBackToStaleRoomContent() {
        val draft = draft(
            conversations = listOf(directChat().copy(lastMessageText = "do not resurrect")),
            messages = listOf(textMessage("legacy", "do not resurrect")),
            showPreviews = true,
            nativeHistories = listOf(MlsWidgetHistory("c1", newest = null, incoming = emptyList())),
        )
        assertEquals(WidgetContentKind.None, draft.snapshot.chats.single().subtitleKind)
        assertNull(draft.snapshot.chats.single().subtitle)
        assertTrue(draft.snapshot.messages.isEmpty())
        assertFalse("do not resurrect" in WidgetSnapshotJson.encodeToString(WidgetSnapshot.serializer(), draft.snapshot))
    }

    @Test
    fun deletedMessagesAreDroppedFromTheFeed() {
        val deleted = textMessage(
            id = "m2",
            body = "",
            contentJson = LocalJson.encodeToString(serializer<MessageContent>(), MessageContent.Deleted),
        )
        val draft = draft(
            conversations = listOf(directChat()),
            messages = listOf(deleted, textMessage("m3", "another")),
            showPreviews = true,
        )

        assertEquals(listOf("m3"), draft.snapshot.messages.map { it.messageId })
    }

    @Test
    fun ownAndSealedMessagesAreNeverShownAsIncoming() {
        val own = textMessage("own", "mine").copy(senderId = viewer, clientId = "own-client")
        val sealed = textMessage("sealed", "cipher").copy(isEncrypted = true, clientId = "sealed-client")
        val draft = draft(
            conversations = listOf(directChat()),
            messages = listOf(own, sealed, textMessage("plain", "visible")),
            showPreviews = true,
        )

        assertEquals(listOf("plain"), draft.snapshot.messages.map { it.messageId })
    }

    @Test
    fun busyChatCannotStarveOtherConversations() {
        val draft = draft(
            conversations = listOf(directChat(), directChat(id = "c2", peer = "peer-2", name = "Grace")),
            // Six newest messages from one chat, one older from another: without the cap the
            // "previous message" buttons would never reach Grace.
            messages = (1..6).map { index ->
                textMessage(
                    "busy-$index",
                    "busy $index",
                    conversationId = "c1",
                    micros = 1_700_000_000_000_000L + index * 1_000_000L,
                )
            } + textMessage(
                "quiet-1",
                "quiet",
                conversationId = "c2",
                micros = 1_699_999_999_000_000L,
            ),
            showPreviews = true,
        )

        val perChat = draft.snapshot.messages.groupingBy { it.conversationId }.eachCount()
        assertTrue(perChat.getValue("c1") <= WidgetContract.PER_CHAT_CAP)
        assertEquals(1, perChat["c2"])
        assertEquals(draft.snapshot.messages.sortedByDescending { it.sentAtEpochMillis }, draft.snapshot.messages)
    }

    @Test
    fun archivedChatsAreExcludedFromRowsMessagesAndUnreadTotal() {
        val archived = directChat(id = "c-archived", peer = "other", name = "Archived", unread = 99)
            .copy(archivedAtMicros = 1L)
        val draft = draft(
            conversations = listOf(directChat(), archived),
            messages = listOf(
                textMessage("visible", "visible", conversationId = "c1"),
                textMessage("hidden", "hidden", conversationId = "c-archived"),
            ),
            showPreviews = true,
        )

        assertEquals(listOf("c1"), draft.snapshot.chats.map { it.conversationId })
        assertEquals(2, draft.snapshot.unreadTotal)
        assertEquals(listOf("visible"), draft.snapshot.messages.map { it.messageId })
    }

    @Test
    fun cleartextAvatarUrlsAreNeverDownloaded() {
        val draft = draft(
            conversations = listOf(directChat().copy(peerAvatarUrl = "http://example.test/a.jpg")),
            messages = listOf(textMessage("m1", "hello")),
            showPreviews = true,
        )

        assertTrue(draft.avatarRefs.isEmpty())
        draft.snapshot.chats.forEach { assertNull(it.avatarFileName) }
        draft.snapshot.messages.forEach { assertNull(it.avatarFileName) }
    }

    @Test
    fun signedOutSnapshotHasNoDataAndIsDecodable() {
        val json = WidgetSnapshotJson.encodeToString(WidgetSnapshot.serializer(), WidgetSnapshot.SignedOut)
        val decoded = WidgetSnapshotJson.decodeFromString(WidgetSnapshot.serializer(), json)

        assertFalse(decoded.signedIn)
        assertTrue(decoded.chats.isEmpty())
        assertTrue(decoded.messages.isEmpty())
        assertEquals(0, decoded.unreadTotal)
        assertNull(decoded.darkTheme)
        assertTrue(json.contains("\"signedIn\":false"))
    }

    private fun draft(
        conversations: List<ConversationEntity>,
        messages: List<MessageEntity>,
        showPreviews: Boolean,
        darkTheme: Boolean? = null,
        nativeHistories: List<MlsWidgetHistory> = emptyList(),
    ) = buildWidgetDraft(
        viewerId = viewer,
        conversations = conversations,
        messages = messages,
        showPreviews = showPreviews,
        darkTheme = darkTheme,
        nowEpochMillis = now,
        nativeHistories = nativeHistories,
    )

    private fun directChat(
        id: String = "c1",
        peer: String = this.peer,
        name: String = "Ada Lovelace",
        unread: Int = 2,
    ): ConversationEntity = ConversationEntity(
        id = id,
        lastActivityMicros = 1_700_000_000_000_000,
        peerId = peer,
        peerUsername = "ada",
        peerDisplayName = name,
        peerAvatarUrl = "https://example.test/avatars/ada.jpg",
        peerLastReadMicros = null,
        unreadCount = unread,
        lastMessageId = "m1",
        lastMessageSenderId = peer,
        lastMessageKind = "Text",
        lastMessageText = "Hello from Ada",
        lastMessageSentMicros = 1_700_000_000_000_000,
        lastMessageAttachmentCount = 0,
        lastMessageFileName = null,
        lastMessageDurationMillis = null,
    )

    private fun textMessage(
        id: String,
        body: String,
        contentJson: String? = null,
        conversationId: String = "c1",
        micros: Long = 1_700_000_000_000_000,
    ): MessageEntity = MessageEntity(
        id = id,
        conversationId = conversationId,
        senderId = peer,
        clientId = "client-$id",
        sentAtMicros = micros,
        contentJson = contentJson ?: LocalJson.encodeToString(
            serializer<MessageContent>(),
            MessageContent.Text(body),
        ),
    )
}
