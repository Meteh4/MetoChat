@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import com.metoly.metochat.core.crypto.EncryptedMessage
import com.metoly.metochat.core.network.SupabaseJson
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** RPC-only access to the short-lived `device_link_requests` ciphertext relay (ADR 0052). */
internal class SupabaseDeviceLinkRemoteDataSource(
    private val supabase: SupabaseClient,
) : DeviceLinkRemoteDataSource {

    override suspend fun createRequest(token: String, targetPublicKey: String): String {
        val response = supabase.postgrest.rpc(
            function = CREATE_RPC,
            parameters = buildJsonObject {
                put("p_token", token)
                put("p_target_public_key", targetPublicKey)
            },
        ).decodeAs<JsonElement>()
        return (response as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: error("Device link request was not created")
    }

    override suspend fun completeRequest(requestId: String, token: String, envelope: EncryptedMessage) {
        supabase.postgrest.rpc(
            function = COMPLETE_RPC,
            parameters = buildJsonObject {
                put("p_request_id", requestId)
                put("p_token", token)
                put("p_ciphertext", envelope.ciphertext)
                put("p_nonce", envelope.nonce)
                put("p_sender_key_id", envelope.senderKeyId)
            },
        )
    }

    override suspend fun consumeRequest(requestId: String, token: String): EncryptedMessage? {
        val response = supabase.postgrest.rpc(
            function = CONSUME_RPC,
            parameters = buildJsonObject {
                put("p_request_id", requestId)
                put("p_token", token)
            },
        ).decodeAs<JsonElement>()
        if (response == JsonNull) return null
        return response.decodeAs<DeviceLinkEnvelopeDto>().toDomain()
    }

    private companion object {
        const val CREATE_RPC = "create_device_link_request"
        const val COMPLETE_RPC = "complete_device_link_request"
        const val CONSUME_RPC = "consume_device_link_request"
    }
}

private inline fun <reified T> JsonElement.decodeAs(): T = SupabaseJson.decodeFromJsonElement(this)
