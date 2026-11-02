@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * MLS-from-birth creation, separate from the old chat/group RPCs that write plaintext content.
 * The returned ID is ONLY a protected empty conversation: it cannot send or display MLS content
 * until a real native Welcome/Commit path has established the group on every installation.
 */
public interface MlsConversationCreationRemoteDataSource {
    public suspend fun createDirect(friendId: String): String

    /** No plaintext group title or member-added message is accepted by this RPC. */
    public suspend fun createGroup(memberIds: List<String>): String

    /** Retry the SAME client-selected UUID after an unknown response. The name and its MLS
     * client ID stay in the native vault; this request contains ONLY member UUIDs. */
    public suspend fun createNamedGroup(conversationId: String, memberIds: List<String>): String
}

internal class SupabaseMlsConversationCreationRemoteDataSource(
    private val supabase: SupabaseClient,
) : MlsConversationCreationRemoteDataSource {
    override suspend fun createDirect(friendId: String): String =
        supabase.postgrest.rpc("create_mls_direct_conversation", buildJsonObject {
            put("p_friend_id", friendId)
        }).decodeAs<String>()

    override suspend fun createGroup(memberIds: List<String>): String =
        supabase.postgrest.rpc("create_mls_group_conversation", buildJsonObject {
            put("p_member_ids", buildJsonArray {
                memberIds.forEach { add(JsonPrimitive(it)) }
            })
        }).decodeAs<String>()

    override suspend fun createNamedGroup(conversationId: String, memberIds: List<String>): String =
        supabase.postgrest.rpc("create_mls_group_conversation_with_id", buildJsonObject {
            put("p_conversation_id", conversationId)
            put("p_member_ids", buildJsonArray { memberIds.forEach { add(JsonPrimitive(it)) } })
        }).decodeAs<String>()
}
