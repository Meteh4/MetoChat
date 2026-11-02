@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.conversation

import com.metoly.metochat.core.network.SupabaseJson
import com.metoly.metochat.core.network.conversation.dto.ConversationParticipantDto
import com.metoly.metochat.core.network.conversation.dto.ConversationPreviewDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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

    @Test
    fun groupReadCursorsDecodeAsLongAndJoinOnlyACompleteCurrentMemberSnapshot() {
        val cursors = SupabaseJson.decodeFromString<List<MlsGroupReadCursorDto>>(
            """[{"conversation_id":"group-1","user_id":"me","read_delivery_order":0,"join_delivery_order":0},
               {"conversation_id":"group-1","user_id":"bob","read_delivery_order":4294967297,"join_delivery_order":0},
               {"conversation_id":"group-1","user_id":"late","read_delivery_order":0,"join_delivery_order":4294967298}]""",
        )
        val group = row("group-1", 0).copy(
            conversationKind = "group", participants = listOf("me", "bob", "late").map {
                ConversationParticipantDto(userId = it, username = it, role = "member")
            },
        )
        val merged = mergeMlsGroupReadCursors(listOf(group), cursors).single()
        assertEquals(listOf(0L, 4294967297L, 0L), merged.participants.map { it.mlsReadDeliveryOrder })
        assertEquals(listOf(0L, 0L, 4294967298L), merged.participants.map { it.mlsJoinDeliveryOrder })
        val listDtoJson = SupabaseJson.encodeToString(ConversationParticipantDto.serializer(), merged.participants[1])
        assertFalse(listDtoJson.contains("mlsReadDeliveryOrder"))
        assertFalse(listDtoJson.contains("mlsJoinDeliveryOrder"))
        assertEquals(group, mergeMlsGroupReadCursors(listOf(group), cursors.dropLast(1)).single(),
            "A concurrent join must not leave a falsely complete receipt")
        assertEquals(group, mergeMlsGroupReadCursors(listOf(group), cursors + cursors[1]).single())
        assertEquals(group, mergeMlsGroupReadCursors(listOf(group), cursors.dropLast(1) +
            cursors.last().copy(readDeliveryOrder = -1)).single())
        assertEquals(group, mergeMlsGroupReadCursors(listOf(group), emptyList()).single(),
            "An older server has no native read-cursor evidence")
        assertEquals(row("direct-1", 0),
            mergeMlsGroupReadCursors(listOf(row("direct-1", 0)), cursors).single())
    }

    private fun row(id: String, legacyUnread: Int): ConversationPreviewDto = ConversationPreviewDto(
        conversationId = id, createdAt = Instant.parse("2026-11-01T12:00:00Z"), unreadCount = legacyUnread,
    )
}
