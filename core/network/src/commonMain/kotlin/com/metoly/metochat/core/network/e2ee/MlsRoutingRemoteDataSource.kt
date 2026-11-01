@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Authoritative participant-scoped routing hint, including a conversation before its first
 * Welcome. A transport failure must never be interpreted as `false` (legacy is allowed).
 * The backend still rejects legacy writes and raw uploads independently of this answer.
 */
public interface MlsRoutingRemoteDataSource {
    public suspend fun requiresMls(conversationId: String): Boolean
}

internal class SupabaseMlsRoutingRemoteDataSource(
    private val supabase: SupabaseClient,
) : MlsRoutingRemoteDataSource {
    override suspend fun requiresMls(conversationId: String): Boolean =
        supabase.postgrest.rpc("get_conversation_mls_requirement", buildJsonObject {
            put("p_conversation_id", conversationId)
        }).decodeAs<Boolean>()
}
