@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Server-visible group authorization metadata only. It never carries a group title, system
 * message, MLS Commit, Welcome, signing key or local verification decision. The RPC validates
 * the active MLS roster, live installation session and administrator under the conversation lock. */
public interface MlsGroupRoleRemoteDataSource {
    public suspend fun setMemberRole(
        senderDeviceId: String, conversationId: String, targetUserId: String, role: String,
    ): Boolean
}

internal class SupabaseMlsGroupRoleRemoteDataSource(
    private val supabase: SupabaseClient,
) : MlsGroupRoleRemoteDataSource {
    override suspend fun setMemberRole(
        senderDeviceId: String, conversationId: String, targetUserId: String, role: String,
    ): Boolean = supabase.postgrest.rpc("set_mls_group_member_role", buildJsonObject {
        put("p_sender_device_id", senderDeviceId)
        put("p_conversation_id", conversationId)
        put("p_target_id", targetUserId)
        put("p_role", role)
    }).decodeAs<Boolean>()
}
