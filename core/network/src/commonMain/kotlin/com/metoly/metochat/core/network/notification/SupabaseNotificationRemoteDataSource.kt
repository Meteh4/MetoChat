@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.notification

import com.metoly.metochat.core.network.notification.dto.NotificationPreferencesDto
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlin.time.Instant
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class SupabaseNotificationRemoteDataSource(
    private val supabase: SupabaseClient,
) : NotificationRemoteDataSource {

    override suspend fun fetchPreferences(): NotificationPreferencesDto =
        supabase.postgrest.rpc("get_notification_preferences").decodeAs<NotificationPreferencesDto>()

    override suspend fun updatePreferences(preferences: NotificationPreferencesDto): NotificationPreferencesDto =
        supabase.postgrest
            .rpc(
                "set_notification_preferences",
                buildJsonObject {
                    put("p_messages_enabled", preferences.messagesEnabled)
                    put("p_groups_enabled", preferences.groupsEnabled)
                    put("p_friend_requests_enabled", preferences.friendRequestsEnabled)
                    put("p_preview_enabled", preferences.previewEnabled)
                    put("p_mentions_enabled", preferences.mentionsEnabled)
                },
            )
            .decodeAs<NotificationPreferencesDto>()

    override suspend fun setConversationMuted(conversationId: String, mutedUntil: Instant?) {
        supabase.postgrest.rpc(
            "set_conversation_muted",
            buildJsonObject {
                put("p_conversation_id", conversationId)
                put("p_muted_until", mutedUntil?.toString())
            },
        )
    }

    override suspend fun registerDevice(platform: String, token: String) {
        supabase.postgrest.rpc(
            "register_device_token",
            buildJsonObject {
                put("p_platform", platform)
                put("p_token", token)
            },
        )
    }

    override suspend fun unregisterDevice(token: String) {
        supabase.postgrest.rpc("unregister_device_token", buildJsonObject { put("p_token", token) })
    }
}
