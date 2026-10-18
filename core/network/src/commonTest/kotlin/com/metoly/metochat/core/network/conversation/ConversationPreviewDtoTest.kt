@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.conversation

import com.metoly.metochat.core.network.SupabaseJson
import com.metoly.metochat.core.network.conversation.dto.ConversationPreviewDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class ConversationPreviewDtoTest {

    @Test
    fun conversationWithoutVisibleMessageDecodesWithNullLastMessageColumns() {
        // What the list RPC returns for a chat just created, or re-opened after "delete chat":
        // every `last_message_*` column of the outer join is an explicit null.
        val rows = """
            [{"conversation_id":"c1","created_at":"2026-10-15T09:00:00+00:00","last_message_at":null,
              "peer_id":"p1","peer_username":"peer","peer_display_name":null,"peer_avatar_url":null,
              "peer_last_read_at":null,"last_message_id":null,"last_message_sender_id":null,
              "last_message_kind":null,"last_message_body":null,"last_message_attachment_count":null,
              "last_message_file_name":null,"last_message_duration_ms":null,"last_message_created_at":null,
              "unread_count":0,"last_message_deleted":false,"muted_until":null}]
        """.trimIndent()

        val row = SupabaseJson.decodeFromString<List<ConversationPreviewDto>>(rows).single()

        assertEquals("c1", row.conversationId)
        assertNull(row.lastMessageId)
        assertNull(row.lastMessageAttachmentCount)
    }

    @Test
    fun nullInColumnDeclaredNonNullFallsBackToTheDefault() {
        val row = """{"conversation_id":"c1","created_at":"2026-10-15T09:00:00+00:00","unread_count":null,
            "last_message_deleted":null,"conversation_kind":null,"participants":null}"""

        val decoded = SupabaseJson.decodeFromString<ConversationPreviewDto>(row)

        assertEquals(0, decoded.unreadCount)
        assertFalse(decoded.lastMessageDeleted)
        assertEquals("direct", decoded.conversationKind)
        assertEquals(emptyList(), decoded.participants)
    }
}
