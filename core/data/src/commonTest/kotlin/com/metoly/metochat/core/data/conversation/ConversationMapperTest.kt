@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.conversation

import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationParticipant
import com.metoly.metochat.core.model.conversation.ConversationRole
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.network.conversation.dto.ConversationParticipantDto
import com.metoly.metochat.core.network.conversation.dto.ConversationPreviewDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class ConversationMapperTest {

    @Test
    fun groupPreviewMapsMembersAndReadCursorWithoutInventingPeer() {
        val readAt = Instant.parse("2026-10-11T12:30:00Z")
        val dto = ConversationPreviewDto(
            conversationId = "group-id",
            createdAt = Instant.parse("2026-10-10T09:00:00Z"),
            peerLastReadAt = readAt,
            conversationKind = "group",
            conversationTitle = "Project crew",
            currentUserRole = "admin",
            participants = listOf(
                ConversationParticipantDto(
                    userId = "member-id",
                    username = "member",
                    displayName = "Member Name",
                    avatarUrl = "https://example.test/avatar.png",
                    role = "member",
                ),
            ),
        )

        val preview = dto.toDomain()

        assertNull(preview.peer)
        assertEquals(ConversationKind.Group, preview.kind)
        assertEquals("Project crew", preview.title)
        assertEquals(ConversationRole.Admin, preview.currentUserRole)
        assertEquals(readAt, preview.peerLastReadAt)
        assertEquals(
            listOf(
                ConversationParticipant(
                    profile = UserProfile(
                        id = UserId("member-id"),
                        username = "member",
                        displayName = "Member Name",
                        avatarUrl = "https://example.test/avatar.png",
                    ),
                    role = ConversationRole.Member,
                ),
            ),
            preview.participants,
        )
        assertEquals(preview, preview.toEntity().toDomain())
    }

    @Test
    fun directPeerMlsOrderSurvivesRoomWithoutTurningLegacyTimeIntoRelayOrder() {
        val legacyRead = Instant.parse("2030-01-01T00:00:00Z")
        val dto = ConversationPreviewDto(
            conversationId = "direct-id", createdAt = Instant.parse("2026-10-10T09:00:00Z"),
            peerId = "peer-id", peerUsername = "peer", peerLastReadAt = legacyRead,
            peerMlsReadDeliveryOrder = 40, peerMlsJoinDeliveryOrder = 12,
        )
        val preview = dto.toDomain()
        assertEquals(40L, preview.peerMlsReadDeliveryOrder)
        assertEquals(12L, preview.peerMlsJoinDeliveryOrder)
        assertEquals(legacyRead, preview.peerLastReadAt)
        assertEquals(preview, preview.toEntity().toDomain())
        val old = dto.copy(peerMlsReadDeliveryOrder = null, peerMlsJoinDeliveryOrder = null)
            .toDomain().toEntity().toDomain()
        assertNull(old.peerMlsReadDeliveryOrder)
        assertNull(old.peerMlsJoinDeliveryOrder)
        assertEquals(legacyRead, old.peerLastReadAt)
    }

    @Test
    fun pinnedPreviewSurvivesTheStoredCopy() {
        val pinnedAt = Instant.parse("2026-10-20T08:00:00Z")
        val dto = ConversationPreviewDto(
            conversationId = "chat-id",
            createdAt = Instant.parse("2026-10-10T09:00:00Z"),
            peerId = "peer-id",
            peerUsername = "peer",
            pinnedAt = pinnedAt,
        )

        val preview = dto.toDomain()

        assertEquals(pinnedAt, preview.pinnedAt)
        assertTrue(preview.isPinned)
        assertEquals(preview, preview.toEntity().toDomain())
    }

    @Test
    fun archivedPreviewSurvivesTheStoredCopy() {
        val archivedAt = Instant.parse("2026-10-20T09:30:00Z")
        val dto = ConversationPreviewDto(
            conversationId = "chat-id",
            createdAt = Instant.parse("2026-10-10T09:00:00Z"),
            peerId = "peer-id",
            peerUsername = "peer",
            pinnedAt = Instant.parse("2026-10-20T08:00:00Z"),
            archivedAt = archivedAt,
        )

        val preview = dto.toDomain()

        assertEquals(archivedAt, preview.archivedAt)
        assertTrue(preview.isArchived)
        // Archiving and pinning are independent (ADR 0033): the pin is still there.
        assertTrue(preview.isPinned)
        assertEquals(preview, preview.toEntity().toDomain())
    }

    @Test
    fun aMentionOfTheReaderReachesTheChatListRow() {
        val dto = ConversationPreviewDto(
            conversationId = "group-id",
            createdAt = Instant.parse("2026-10-10T09:00:00Z"),
            conversationKind = "group",
            lastMessageId = "message-id",
            lastMessageSenderId = "member-id",
            lastMessageKind = "text",
            lastMessageBody = "Ada, can you look?",
            lastMessageCreatedAt = Instant.parse("2026-10-22T09:00:00Z"),
            lastMessageMentionsMe = true,
        )

        val preview = dto.toDomain()

        assertTrue(preview.lastMessage?.mentionsMe == true)
        // The stored copy keeps it, like every other chat-list field (ADR 0040).
        assertEquals(preview, preview.toEntity().toDomain())
    }

    @Test
    fun anOlderServerWithoutTheMentionColumnReadsAsNotMentioned() {
        val dto = ConversationPreviewDto(
            conversationId = "group-id",
            createdAt = Instant.parse("2026-10-10T09:00:00Z"),
            conversationKind = "group",
            lastMessageId = "message-id",
            lastMessageSenderId = "member-id",
            lastMessageKind = "text",
            lastMessageBody = "Morning",
            lastMessageCreatedAt = Instant.parse("2026-10-22T09:00:00Z"),
        )

        assertEquals(false, dto.toDomain().lastMessage?.mentionsMe)
    }

    @Test
    fun anEncryptedPreviewNeverFallsBackToAnUntrustedBodyInTheServerOrRoomRow() {
        val dto = ConversationPreviewDto(
            conversationId = "sealed-chat",
            createdAt = Instant.parse("2026-10-10T09:00:00Z"),
            lastMessageId = "message-id",
            lastMessageSenderId = "peer-id",
            lastMessageKind = "text",
            lastMessageBody = "forged plaintext preview",
            lastMessageIsEncrypted = true,
            lastMessageCreatedAt = Instant.parse("2026-10-22T09:00:00Z"),
            // A missing nonce is not permission to treat the body as authenticated plaintext.
            lastMessageCiphertext = "unopenable-ciphertext",
        )
        val preview = dto.toDomain()

        assertEquals("", preview.lastMessage?.text)
        assertEquals("", preview.toEntity().lastMessageText)
        val oldEntity = dto.copy(lastMessageIsEncrypted = false).toDomain().toEntity()
            .copy(lastMessageIsEncrypted = true, lastMessageText = "stale body from an old client")
        assertEquals("", oldEntity.toDomain().lastMessage?.text)
    }

    @Test
    fun groupParticipantsCarryTheirOwnReadCursor() {
        val memberReadAt = Instant.parse("2026-10-11T12:45:00Z")
        val dto = ConversationPreviewDto(
            conversationId = "group-id",
            createdAt = Instant.parse("2026-10-10T09:00:00Z"),
            conversationKind = "group",
            conversationTitle = "Project crew",
            participants = listOf(
                ConversationParticipantDto(
                    userId = "reader-id",
                    username = "reader",
                    role = "member",
                    lastReadAt = memberReadAt,
                ),
                ConversationParticipantDto(
                    userId = "silent-id",
                    username = "silent",
                    role = "member",
                ),
            ),
        )

        val participants = dto.toDomain().participants

        assertEquals(memberReadAt, participants[0].lastReadAt)
        assertNull(participants[1].lastReadAt)
    }
}
