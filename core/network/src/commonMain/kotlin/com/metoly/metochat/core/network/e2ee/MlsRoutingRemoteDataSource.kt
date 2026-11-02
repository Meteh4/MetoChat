@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import com.metoly.metochat.core.network.SupabaseJson
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

/**
 * Authoritative participant-scoped routing hint, including a conversation before its first
 * Welcome. A transport failure must never be interpreted as `false` (legacy is allowed).
 * The backend still rejects legacy writes and raw uploads independently of this answer.
 */
public interface MlsRoutingRemoteDataSource {
    public suspend fun requiresMls(conversationId: String): Boolean

    /** Exactly one participant-scoped answer for each ID. A missing key is NOT false. */
    public suspend fun requiresMlsFor(conversationIds: List<String>): Map<String, Boolean>
}

internal class SupabaseMlsRoutingRemoteDataSource(
    private val supabase: SupabaseClient,
) : MlsRoutingRemoteDataSource {
    override suspend fun requiresMls(conversationId: String): Boolean =
        supabase.postgrest.rpc("get_conversation_mls_requirement", buildJsonObject {
            put("p_conversation_id", conversationId)
        }).decodeAs<Boolean>()

    override suspend fun requiresMlsFor(conversationIds: List<String>): Map<String, Boolean> =
        supabase.postgrest.rpc("get_conversation_mls_requirements", buildJsonObject {
            put("p_conversation_ids", SupabaseJson.encodeToJsonElement(
                ListSerializer(String.serializer()), conversationIds,
            ))
        }).decodeAs<Map<String, Boolean>>()
}
