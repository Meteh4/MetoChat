@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.conversation

import com.metoly.metochat.core.network.conversation.dto.ConversationPreviewDto
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The legacy list RPCs are invoker-scoped and cannot SELECT MLS wires. Ask a membership-checked
 * count-only RPC in a single batch per page and add it to the existing legacy unread number. */
internal class MlsUnreadCounts(private val supabase: SupabaseClient) {
    suspend fun enrich(rows: List<ConversationPreviewDto>): List<ConversationPreviewDto> {
        if (rows.isEmpty()) return rows
        val ids = rows.map { it.conversationId }.distinct()
        require(ids.size <= 100) { "Conversation page exceeds the MLS unread count limit" }
        val counts = supabase.postgrest.rpc("get_my_mls_unread_counts", buildJsonObject {
            put("p_conversation_ids", buildJsonArray { ids.forEach { add(JsonPrimitive(it)) } })
        }).decodeList<MlsUnreadCountDto>().associate { it.conversationId to it.unreadCount }
        return mergeMlsUnreadCounts(rows, counts)
    }
}

/** A PostgREST row containing only a conversation ID and its unread MLS count, never a wire. */
@Serializable
internal data class MlsUnreadCountDto(
    @SerialName("conversation_id") val conversationId: String,
    @SerialName("unread_count") val unreadCount: Int,
)

internal fun mergeMlsUnreadCounts(
    rows: List<ConversationPreviewDto>, counts: Map<String, Int>,
): List<ConversationPreviewDto> = rows.map { row ->
    val legacy = row.unreadCount.coerceIn(0, 100)
    val native = counts[row.conversationId]?.coerceIn(0, 100) ?: 0
    row.copy(unreadCount = legacy + native)
}
