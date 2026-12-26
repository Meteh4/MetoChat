@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.user

import com.metoly.metochat.core.network.realtime.RealtimeTopics
import com.metoly.metochat.core.network.realtime.SharedRealtimeChannels
import com.metoly.metochat.core.network.user.dto.DeviceSessionDto
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class SupabaseDeviceSessionRemoteDataSource(
    private val supabase: SupabaseClient,
    private val sharedChannels: SharedRealtimeChannels,
) : DeviceSessionRemoteDataSource {

    override suspend fun listDeviceSessions(): List<DeviceSessionDto> =
        supabase.postgrest
            .rpc(function = LIST_DEVICE_SESSIONS_RPC)
            .decodeList<DeviceSessionDto>()

    override suspend fun registerDeviceSession(
        deviceId: String,
        deviceName: String,
        platform: String,
        osVersion: String?,
        appVersion: String?,
    ) {
        supabase.postgrest.rpc(
            function = REGISTER_DEVICE_SESSION_RPC,
            parameters = buildJsonObject {
                put("p_device_id", deviceId)
                put("p_device_name", deviceName)
                put("p_platform", platform)
                // Both are nullable on the RPC. Wrapping the string explicitly keeps the
                // expression typed as JsonElement; `osVersion ?: JsonNull` would widen to Any
                // (the common supertype of String and JsonNull) and no `put` overload accepts it.
                put("p_os_version", osVersion?.let(::JsonPrimitive) ?: JsonNull)
                put("p_app_version", appVersion?.let(::JsonPrimitive) ?: JsonNull)
            },
        )
    }

    override suspend fun touchDeviceSession() {
        supabase.postgrest.rpc(function = TOUCH_DEVICE_SESSION_RPC)
    }

    override suspend fun revokeDeviceSession(deviceSessionId: String) {
        supabase.postgrest.rpc(
            function = REVOKE_DEVICE_SESSION_RPC,
            parameters = buildJsonObject {
                put("p_device_session_id", deviceSessionId)
            },
        )
    }

    override suspend fun revokeOtherDeviceSessions(): Int =
        supabase.postgrest
            .rpc(function = REVOKE_OTHER_DEVICE_SESSIONS_RPC)
            .data
            .trim()
            .toIntOrNull()
            ?: 0

    override fun observeDeviceSessionSignals(userId: String): Flow<Unit> =
        sharedChannels.signals(
            topic = RealtimeTopics.inbox(userId),
            event = RealtimeTopics.DEVICE_SESSIONS_CHANGED,
        )

    private companion object {
        /** The RPCs of `20261101120000_device_sessions.sql`. */
        const val LIST_DEVICE_SESSIONS_RPC = "list_device_sessions"
        const val REGISTER_DEVICE_SESSION_RPC = "register_device_session"
        const val TOUCH_DEVICE_SESSION_RPC = "touch_device_session"
        const val REVOKE_DEVICE_SESSION_RPC = "revoke_device_session"
        const val REVOKE_OTHER_DEVICE_SESSIONS_RPC = "revoke_other_device_sessions"
    }
}
