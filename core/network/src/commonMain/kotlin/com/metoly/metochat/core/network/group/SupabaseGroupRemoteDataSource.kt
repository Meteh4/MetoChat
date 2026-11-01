@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.group

import com.metoly.metochat.core.network.conversation.dto.ConversationCursorDto
import com.metoly.metochat.core.network.conversation.dto.ConversationPreviewDto
import com.metoly.metochat.core.network.conversation.MlsUnreadCounts
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class SupabaseGroupRemoteDataSource(
    private val supabase: SupabaseClient,
) : GroupRemoteDataSource {
    private val mlsUnread = MlsUnreadCounts(supabase)

    override suspend fun fetchMyGroups(before: ConversationCursorDto?, limit: Int): List<ConversationPreviewDto> = mlsUnread.enrich(
        supabase.postgrest
            .rpc(
                "get_my_group_conversations",
                buildJsonObject {
                    put("p_conversation_id", JsonNull)
                    put("p_before_activity_at", before?.lastActivityAt?.toString())
                    put("p_before_id", before?.id)
                    put("p_limit", limit)
                },
            )
            .decodeList<ConversationPreviewDto>(),
    )

    override suspend fun searchMyGroups(query: String, before: ConversationCursorDto?, limit: Int): List<ConversationPreviewDto> = mlsUnread.enrich(
        supabase.postgrest.rpc(
            "search_my_group_conversations",
            buildJsonObject {
                put("p_query", query)
                put("p_before_activity_at", before?.lastActivityAt?.toString())
                put("p_before_id", before?.id)
                put("p_limit", limit)
            },
        ).decodeList<ConversationPreviewDto>(),
    )

    override suspend fun fetchGroup(conversationId: String): ConversationPreviewDto? =
        supabase.postgrest
            .rpc(
                "get_my_group_conversations",
                buildJsonObject {
                    put("p_conversation_id", conversationId)
                    put("p_before_activity_at", JsonNull)
                    put("p_before_id", JsonNull)
                    put("p_limit", 1)
                },
            )
            .decodeList<ConversationPreviewDto>()
            .firstOrNull()
            ?.let { mlsUnread.enrich(listOf(it)).single() }

    override suspend fun createGroup(title: String, memberIds: List<String>): String =
        supabase.postgrest
            .rpc(
                "create_group_conversation",
                buildJsonObject {
                    put("p_title", title)
                    put("p_member_ids", memberIds.toJsonArray())
                },
            )
            .decodeAs<String>()

    override suspend fun renameGroup(conversationId: String, title: String) {
        supabase.postgrest.rpc(
            "rename_group_conversation",
            buildJsonObject {
                put("p_conversation_id", conversationId)
                put("p_title", title)
            },
        )
    }

    override suspend fun setGroupPhoto(conversationId: String, photoPath: String) {
        supabase.postgrest.rpc(
            "set_group_photo",
            buildJsonObject {
                put("p_conversation_id", conversationId)
                put("p_photo_path", photoPath)
            },
        )
    }

    override suspend fun removeGroupPhoto(conversationId: String) {
        supabase.postgrest.rpc("remove_group_photo", buildJsonObject { put("p_conversation_id", conversationId) })
    }

    override suspend fun addMembers(conversationId: String, memberIds: List<String>) {
        supabase.postgrest.rpc(
            "add_group_members",
            buildJsonObject {
                put("p_conversation_id", conversationId)
                put("p_member_ids", memberIds.toJsonArray())
            },
        )
    }

    override suspend fun removeMember(conversationId: String, memberId: String) {
        supabase.postgrest.rpc(
            "remove_group_member",
            buildJsonObject {
                put("p_conversation_id", conversationId)
                put("p_member_id", memberId)
            },
        )
    }

    override suspend fun updateMemberRole(conversationId: String, memberId: String, role: String) {
        supabase.postgrest.rpc(
            "set_group_member_role",
            buildJsonObject {
                put("p_conversation_id", conversationId)
                put("p_member_id", memberId)
                put("p_role", role)
            },
        )
    }

    override suspend fun leaveGroup(conversationId: String) {
        supabase.postgrest.rpc("leave_group_conversation", buildJsonObject { put("p_conversation_id", conversationId) })
    }
}

private fun List<String>.toJsonArray(): JsonArray = buildJsonArray { forEach { add(JsonPrimitive(it)) } }
