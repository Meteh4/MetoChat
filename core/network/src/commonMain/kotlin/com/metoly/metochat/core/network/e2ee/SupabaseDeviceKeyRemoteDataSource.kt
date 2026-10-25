@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * `publish_device_key` / `get_peer_device_key` (20261113120000_e2ee_key_exchange.sql).
 *
 * The functions are used instead of plain table access because the row is owned by `auth.uid()`
 * server-side: a client must never be able to publish a key for somebody else, and the peer lookup
 * is limited to people the caller already shares a conversation with.
 */
internal class SupabaseDeviceKeyRemoteDataSource(
    private val supabase: SupabaseClient,
) : DeviceKeyRemoteDataSource {

    override suspend fun publishDeviceKey(deviceId: String, publicKey: String, fingerprint: String) {
        supabase.postgrest.rpc(
            function = PUBLISH_DEVICE_KEY_RPC,
            parameters = buildJsonObject {
                put("p_device_id", deviceId)
                put("p_public_key", publicKey)
                put("p_fingerprint", fingerprint)
            },
        )
    }

    override suspend fun fetchDeviceKey(userId: String): String? {
        val response = supabase.postgrest.rpc(
            function = GET_PEER_DEVICE_KEY_RPC,
            parameters = buildJsonObject {
                put("p_user_id", userId)
            },
        )
        // The RPC returns `text`: a JSON string, or `null` when the peer has no key yet.
        val element = response.decodeAs<JsonElement>()
        return (element as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
    }

    private companion object {
        const val PUBLISH_DEVICE_KEY_RPC = "publish_device_key"
        const val GET_PEER_DEVICE_KEY_RPC = "get_peer_device_key"
    }
}
