@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.conversation

import com.metoly.metochat.core.network.conversation.dto.ConversationPreviewDto
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The legacy list RPCs are invoker-scoped and cannot SELECT MLS wires. Ask a membership-checked
 * count-only RPC in a single batch per page and add it to the existing legacy unread number.
 * Group receipts are a separate, optional member-scoped snapshot; without it, never guess a
 * native read from the legacy timestamps embedded in the preview. */
internal class MlsUnreadCounts(private val supabase: SupabaseClient) {
    suspend fun enrich(rows: List<ConversationPreviewDto>): List<ConversationPreviewDto> {
        if (rows.isEmpty()) return rows
        val ids = rows.map { it.conversationId }.distinct()
        require(ids.size <= 100) { "Conversation page exceeds the MLS unread count limit" }
        val counts = supabase.postgrest.rpc("get_my_mls_unread_counts", buildJsonObject {
            put("p_conversation_ids", buildJsonArray { ids.forEach { add(JsonPrimitive(it)) } })
        }).decodeList<MlsUnreadCountDto>().associate { it.conversationId to it.unreadCount }
        val enriched = mergeMlsUnreadCounts(rows, counts)
        val groups = enriched.filter { it.conversationKind == "group" && it.participants.isNotEmpty() }
        if (groups.isEmpty()) return enriched
        val cursors = try {
            supabase.postgrest.rpc("get_my_mls_group_read_cursors", buildJsonObject {
                put("p_conversation_ids", buildJsonArray {
                    groups.map { it.conversationId }.distinct().forEach { add(JsonPrimitive(it)) }
                })
            }).decodeList<MlsGroupReadCursorDto>()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // An older server or a failed metadata request cannot claim any native read.
            return enriched
        }
        return mergeMlsGroupReadCursors(enriched, cursors)
    }
}

/** A PostgREST row containing only a conversation ID and its unread MLS count, never a wire. */
@Serializable
internal data class MlsUnreadCountDto(
    @SerialName("conversation_id") val conversationId: String,
    @SerialName("unread_count") val unreadCount: Int,
)

/** Server metadata only; a receipt does not authenticate an MLS signer or grant send access. */
@Serializable
internal data class MlsGroupReadCursorDto(
    @SerialName("conversation_id") val conversationId: String,
    @SerialName("user_id") val userId: String,
    @SerialName("read_delivery_order") val readDeliveryOrder: Long,
    @SerialName("join_delivery_order") val joinDeliveryOrder: Long,
)

internal fun mergeMlsUnreadCounts(
    rows: List<ConversationPreviewDto>, counts: Map<String, Int>,
): List<ConversationPreviewDto> = rows.map { row ->
    val legacy = row.unreadCount.coerceIn(0, 100)
    val native = counts[row.conversationId]?.coerceIn(0, 100) ?: 0
    row.copy(unreadCount = legacy + native)
}

/** The list and receipt RPCs are separate snapshots. A concurrent join/removal must never make
 * an incomplete roster look fully read: accept cursors only when the current member set exactly
 * matches the preview and all cursor values are nonnegative. Otherwise leave them unknown. */
internal fun mergeMlsGroupReadCursors(
    rows: List<ConversationPreviewDto>, cursors: List<MlsGroupReadCursorDto>,
): List<ConversationPreviewDto> {
    val byConversation = cursors.groupBy { it.conversationId }
    return rows.map { row ->
        if (row.conversationKind != "group" || row.participants.isEmpty()) return@map row
        val members = byConversation[row.conversationId] ?: return@map row
        val previewIds = row.participants.map { it.userId }.toSet()
        if (members.size != previewIds.size || previewIds.size != row.participants.size ||
            members.any { it.userId !in previewIds || it.readDeliveryOrder < 0 || it.joinDeliveryOrder < 0 } ||
            members.map { it.userId }.toSet().size != members.size
        ) return@map row
        val byUser = members.associateBy { it.userId }
        row.copy(participants = row.participants.map { participant ->
            val cursor = byUser.getValue(participant.userId)
            participant.copy(
                mlsReadDeliveryOrder = cursor.readDeliveryOrder,
                mlsJoinDeliveryOrder = cursor.joinDeliveryOrder,
            )
        })
    }
}
