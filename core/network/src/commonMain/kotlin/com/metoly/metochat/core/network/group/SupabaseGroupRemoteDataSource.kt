@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.group

import com.metoly.metochat.core.network.LegacyContentDisabledException
import com.metoly.metochat.core.network.conversation.dto.ConversationCursorDto
import com.metoly.metochat.core.network.conversation.dto.ConversationPreviewDto
import com.metoly.metochat.core.network.conversation.MlsUnreadCounts
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.json.JsonNull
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
        throw LegacyContentDisabledException()

    override suspend fun renameGroup(conversationId: String, title: String) {
        throw LegacyContentDisabledException()
    }

    override suspend fun setGroupPhoto(conversationId: String, photoPath: String) {
        throw LegacyContentDisabledException()
    }

    override suspend fun removeGroupPhoto(conversationId: String) {
        supabase.postgrest.rpc("remove_group_photo", buildJsonObject { put("p_conversation_id", conversationId) })
    }

    override suspend fun addMembers(conversationId: String, memberIds: List<String>) {
        throw LegacyContentDisabledException()
    }

    override suspend fun removeMember(conversationId: String, memberId: String) {
        throw LegacyContentDisabledException()
    }

    override suspend fun updateMemberRole(conversationId: String, memberId: String, role: String) {
        throw LegacyContentDisabledException()
    }

    override suspend fun leaveGroup(conversationId: String) {
        throw LegacyContentDisabledException()
    }
}
