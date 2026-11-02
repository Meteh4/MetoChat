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
 * Read receipts are separate, optional member-scoped snapshots; without them never guess a
 * native read from the legacy timestamps embedded in the preview. */
internal class MlsUnreadCounts(private val supabase: SupabaseClient) {
    suspend fun enrich(rows: List<ConversationPreviewDto>): List<ConversationPreviewDto> {
        if (rows.isEmpty()) return rows
        val ids = rows.map { it.conversationId }.distinct()
        require(ids.size <= 100) { "Conversation page exceeds the MLS unread count limit" }
        val counts = supabase.postgrest.rpc("get_my_mls_unread_counts", batch(ids))
            .decodeList<MlsUnreadCountDto>().associate { it.conversationId to it.unreadCount }
        val enriched = mergeMlsUnreadCounts(rows, counts)
        val groups = enriched.filter { it.conversationKind == "group" && it.participants.isNotEmpty() }
        val groupCursors = if (groups.isEmpty()) null else try {
            supabase.postgrest.rpc("get_my_mls_group_read_cursors",
                batch(groups.map { it.conversationId }.distinct())).decodeList<MlsGroupReadCursorDto>()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // An older server or a failed metadata request cannot claim any native read.
            null
        }
        val withGroups = groupCursors?.let { mergeMlsGroupReadCursors(enriched, it) } ?: enriched
        val directs = withGroups.filter { it.conversationKind == "direct" && it.peerId != null }
        if (directs.isEmpty()) return withGroups
        val directCursors = try {
            supabase.postgrest.rpc("get_my_mls_direct_peer_read_cursors",
                batch(directs.map { it.conversationId }.distinct())).decodeList<MlsDirectPeerReadCursorDto>()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Missing/failing direct RPC must not affect group receipts or legacy list loading.
            return withGroups
        }
        return mergeMlsDirectPeerReadCursors(withGroups, directCursors)
    }

    private fun batch(ids: List<String>) = buildJsonObject {
        put("p_conversation_ids", buildJsonArray { ids.forEach { add(JsonPrimitive(it)) } })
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

/** A direct peer's MLS read and join boundaries, NOT a proof of independent identity. */
@Serializable
internal data class MlsDirectPeerReadCursorDto(
    @SerialName("conversation_id") val conversationId: String,
    @SerialName("peer_id") val peerId: String,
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

/** A direct chat has exactly one current peer. A mismatched peer, duplicate row or absent RPC
 * cannot show Seen, even if a legacy list response claims a newer wall-clock last_read_at. */
internal fun mergeMlsDirectPeerReadCursors(
    rows: List<ConversationPreviewDto>, cursors: List<MlsDirectPeerReadCursorDto>,
): List<ConversationPreviewDto> {
    val byConversation = cursors.groupBy { it.conversationId }
    return rows.map { row ->
        if (row.conversationKind != "direct" || row.peerId == null) return@map row
        val matching = byConversation[row.conversationId] ?: return@map row
        if (matching.size != 1) return@map row
        val cursor = matching.single()
        if (cursor.peerId != row.peerId || cursor.readDeliveryOrder < 0 || cursor.joinDeliveryOrder < 0)
            return@map row
        row.copy(peerMlsReadDeliveryOrder = cursor.readDeliveryOrder,
            peerMlsJoinDeliveryOrder = cursor.joinDeliveryOrder)
    }
}
