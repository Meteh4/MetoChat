@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.conversation

import com.metoly.metochat.core.network.SupabaseJson
import com.metoly.metochat.core.network.conversation.dto.ConversationPreviewDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class MlsUnreadCountsTest {
    @Test
    fun realisticCountOnlyPostgrestRowsDecodeAndCombineWithTheLegacyPreview() {
        val counts = SupabaseJson.decodeFromString<List<MlsUnreadCountDto>>(
            """[{"conversation_id":"direct-1","unread_count":3},
               {"conversation_id":"group-2","unread_count":5}]""",
        ).associate { it.conversationId to it.unreadCount }
        val rows = listOf(
            row("direct-1", legacyUnread = 1),
            row("group-2", legacyUnread = 0),
            row("legacy-3", legacyUnread = 2),
        )
        val result = mergeMlsUnreadCounts(rows, counts)
        assertEquals(listOf(4, 5, 2), result.map { it.unreadCount })
        assertEquals(rows.map { it.conversationId }, result.map { it.conversationId })
    }

    @Test
    fun aBadCountCannotUnderflowOrOverflowTheLocalBadge() {
        val rows = listOf(row("bad", -1), row("huge", 200))
        assertEquals(listOf(0, 200),
            mergeMlsUnreadCounts(rows, mapOf("bad" to -5, "huge" to Int.MAX_VALUE)).map { it.unreadCount })
    }

    private fun row(id: String, legacyUnread: Int): ConversationPreviewDto = ConversationPreviewDto(
        conversationId = id, createdAt = Instant.parse("2026-11-01T12:00:00Z"), unreadCount = legacyUnread,
    )
}
