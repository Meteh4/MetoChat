@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.conversation

import com.metoly.metochat.core.network.conversation.dto.ConversationCursorDto
import com.metoly.metochat.core.network.conversation.dto.ConversationPreviewDto
import com.metoly.metochat.core.network.realtime.RealtimeTopics
import com.metoly.metochat.core.network.realtime.SharedRealtimeChannels
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

internal class SupabaseConversationRemoteDataSource(
    private val supabase: SupabaseClient,
    private val channels: SharedRealtimeChannels,
) : ConversationRemoteDataSource {
    private val mlsUnread = MlsUnreadCounts(supabase)

    override suspend fun fetchMyConversations(
        before: ConversationCursorDto?,
        limit: Int,
        archived: Boolean,
    ): List<ConversationPreviewDto> = mlsUnread.enrich(
        supabase.postgrest
            .rpc(
                "get_my_conversations",
                buildJsonObject {
                    put("p_before_activity_at", before?.lastActivityAt?.toString())
                    put("p_before_id", before?.id)
                    put("p_before_pinned", before?.pinned)
                    put("p_archived", archived)
                    put("p_limit", limit)
                },
            )
            .decodeList<ConversationPreviewDto>(),
    )

    override suspend fun searchMyConversations(
        query: String,
        before: ConversationCursorDto?,
        limit: Int,
        archived: Boolean,
    ): List<ConversationPreviewDto> = mlsUnread.enrich(
        supabase.postgrest
            .rpc(
                "search_my_conversations",
                buildJsonObject {
                    put("p_query", query)
                    put("p_before_activity_at", before?.lastActivityAt?.toString())
                    put("p_before_id", before?.id)
                    put("p_before_pinned", before?.pinned)
                    put("p_archived", archived)
                    put("p_limit", limit)
                },
            )
            .decodeList<ConversationPreviewDto>(),
    )

    override suspend fun fetchConversation(conversationId: String): ConversationPreviewDto? =
        supabase.postgrest
            .rpc("get_my_conversations", buildJsonObject { put("p_conversation_id", conversationId) })
            .decodeList<ConversationPreviewDto>()
            .firstOrNull()
            ?.let { mlsUnread.enrich(listOf(it)).single() }

    override suspend fun createDirectConversation(friendId: String): String =
        supabase.postgrest
            .rpc("create_direct_conversation", buildJsonObject { put("p_friend_id", friendId) })
            .decodeAs<String>()

    override suspend fun deleteConversation(conversationId: String) {
        supabase.postgrest.rpc("delete_conversation", buildJsonObject { put("p_conversation_id", conversationId) })
    }

    override suspend fun markAsRead(conversationId: String, lastMessageId: String) {
        supabase.postgrest.rpc(
            "mark_conversation_read",
            buildJsonObject {
                put("p_conversation_id", conversationId)
                put("p_last_message_id", lastMessageId)
            },
        )
    }

    override suspend fun markMlsAsRead(conversationId: String, lastMessageId: String): Long =
        supabase.postgrest.rpc(
            "mark_mls_conversation_read_confirmed",
            buildJsonObject {
                put("p_conversation_id", conversationId)
                put("p_last_message_id", lastMessageId)
            },
        ).decodeAs<Long>()

    override suspend fun setConversationPinned(conversationId: String, pinned: Boolean) {
        supabase.postgrest.rpc(
            "set_conversation_pinned",
            buildJsonObject {
                put("p_conversation_id", conversationId)
                put("p_pinned", pinned)
            },
        )
    }

    override suspend fun setConversationArchived(conversationId: String, archived: Boolean) {
        supabase.postgrest.rpc(
            "set_conversation_archived",
            buildJsonObject {
                put("p_conversation_id", conversationId)
                put("p_archived", archived)
            },
        )
    }

    // One shared `inbox:<user>` channel serves the chat list and every open chat screen.
    override fun conversationChanges(userId: String, conversationId: String?): Flow<Unit> = channels.signals(
        topic = RealtimeTopics.inbox(userId),
        event = RealtimeTopics.CONVERSATIONS_CHANGED,
        accept = { payload ->
            conversationId == null ||
                (payload as? JsonObject)?.get(RealtimeTopics.CONVERSATION_ID_KEY)?.jsonPrimitive?.contentOrNull
                    ?.equals(conversationId, ignoreCase = true) != false
        },
    )
}
