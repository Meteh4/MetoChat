@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.conversations.impl.ui.model

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.LastMessagePreview
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.ui.time.DateLabel
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class ConversationItemUiMapperTest {

    private val jane = UserProfile(id = UserId("jane"), username = "jane", displayName = "Jane Doe")
    private val today = LocalDate(2026, 10, 8)
    private val now = Instant.parse("2026-10-08T14:10:00Z")

    private fun preview(
        lastMessage: LastMessagePreview? = null,
        unreadCount: Int = 0,
        mutedUntil: Instant? = null,
        pinnedAt: Instant? = null,
    ) = ConversationPreview(
        id = ConversationId("conversation"),
        peer = jane,
        lastActivityAt = Instant.parse("2026-10-07T09:00:00Z"),
        lastMessage = lastMessage,
        unreadCount = unreadCount,
        mutedUntil = mutedUntil,
        pinnedAt = pinnedAt,
    )

    private fun lastMessage(
        sender: UserId,
        text: String = "Hi",
        kind: MessageKind = MessageKind.Text,
        attachmentCount: Int = 0,
        fileName: String? = null,
        durationMillis: Long? = null,
    ) = LastMessagePreview(
        id = MessageId("message"),
        senderId = sender,
        kind = kind,
        text = text,
        sentAt = Instant.parse("2026-10-08T14:05:00Z"),
        attachmentCount = attachmentCount,
        fileName = fileName,
        durationMillis = durationMillis,
    )

    private fun ConversationPreview.map(online: Set<UserId> = emptySet()) = toItemUi(online, TimeZone.UTC, today, now)

    @Test
    fun chatsTabGroupRowUsesOnlyTheAuthenticatedInlineAvatarWhenPresent() {
        val inline = "data:image/png;base64,opened-native-photo"
        val item = preview().copy(peer = null, kind = ConversationKind.Group,
            title = "Private group", groupPhotoPath = null, groupPhotoInline = inline).map()
        assertTrue(item.isGroup)
        assertEquals("Private group", item.nickname)
        assertEquals(inline, item.groupPhotoInline)
        assertNull(item.groupPhotoPath)
        assertNull(item.peerId)
    }

    @Test
    fun conversationWithoutMessagesShowsWhenItStarted() {
        val item = preview().map(online = setOf(jane.id))

        assertEquals("jane", item.peerId)
        assertEquals("@jane", item.nickname)
        assertTrue(item.isOnline)
        assertNull(item.lastMessage)
        assertNull(item.unreadBadge)
        assertEquals(DateLabel.Yesterday, item.timestamp)
    }

    @Test
    fun lastMessageIsShownOnOneLineWithItsTime() {
        val item = preview(lastMessage(jane.id, text = "Line one\n\n  line two")).map()

        assertEquals(LastMessageUi(kind = MessageKind.Text, text = "Line one line two"), item.lastMessage)
        assertFalse(item.isLastMessageMine)
        assertEquals(DateLabel.Text("14:05"), item.timestamp)
    }

    /**
     * A sealed message arrives as a text row with no body — the server never saw what it says
     * (ADR 0048 §2.6) — so the row says that the message is encrypted instead of looking empty.
     */
    @Test
    fun aSealedLastMessageIsNamedRatherThanShownEmpty() {
        val item = preview(lastMessage(jane.id, text = "")).map()

        assertEquals(LastMessageUi(kind = MessageKind.Encrypted, text = ""), item.lastMessage)
    }

    @Test
    fun ownLastMessageIsMarked() {
        assertTrue(preview(lastMessage(UserId("me"))).map().isLastMessageMine)
    }

    @Test
    fun voiceMessageCarriesItsLength() {
        val item = preview(lastMessage(jane.id, text = "", kind = MessageKind.Audio, durationMillis = 7_400)).map()

        assertEquals(LastMessageUi(kind = MessageKind.Audio, text = "", detail = "0:07"), item.lastMessage)
    }

    @Test
    fun documentCarriesItsFileName() {
        val message = lastMessage(jane.id, text = "", kind = MessageKind.Document, attachmentCount = 1, fileName = "cv.pdf")

        assertEquals("cv.pdf", preview(message).map().lastMessage?.detail)
    }

    @Test
    fun audioFileCarriesItsFileNameAndCaption() {
        val message = lastMessage(
            jane.id,
            text = "Our song",
            kind = MessageKind.AudioFile,
            attachmentCount = 1,
            fileName = "Song.mp3",
            durationMillis = 213_000,
        )

        assertEquals(
            LastMessageUi(kind = MessageKind.AudioFile, text = "Our song", attachmentCount = 1, detail = "Song.mp3"),
            preview(message).map().lastMessage,
        )
    }

    @Test
    fun albumCarriesItsPhotoCount() {
        val message = lastMessage(jane.id, text = " Trip \n", kind = MessageKind.MultiImage, attachmentCount = 4)
        val item = preview(message).map().lastMessage

        assertEquals(LastMessageUi(kind = MessageKind.MultiImage, text = "Trip", attachmentCount = 4), item)
    }

    @Test
    fun unreadCountIsCapped() {
        assertEquals("7", preview(unreadCount = 7).map().unreadBadge)
        assertEquals("99+", preview(unreadCount = 100).map().unreadBadge)
    }

    @Test
    fun aConversationIsMarkedMutedOnlyWhileTheMuteLasts() {
        assertFalse(preview().map().isMuted)
        // A mute in the past has expired: the row looks normal again.
        assertFalse(preview(mutedUntil = Instant.parse("2026-10-08T13:00:00Z")).map().isMuted)
        assertTrue(preview(mutedUntil = Instant.parse("2026-10-08T15:00:00Z")).map().isMuted)
        assertTrue(preview(mutedUntil = Instant.parse("9999-12-31T23:59:59Z")).map().isMuted)
    }

    @Test
    fun aPinnedConversationStaysPinned() {
        assertFalse(preview().map().isPinned)
        // A pin is an instant in the past that never expires: the row keeps its pin icon.
        assertTrue(preview(pinnedAt = Instant.parse("2026-10-01T09:00:00Z")).map().isPinned)
    }
}
