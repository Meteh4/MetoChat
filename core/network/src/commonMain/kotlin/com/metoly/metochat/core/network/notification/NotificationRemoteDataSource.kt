@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.notification

import com.metoly.metochat.core.network.notification.dto.NotificationPreferencesDto
import kotlin.time.Instant

/**
 * Notification preferences, per-conversation mute and device registrations. Methods throw
 * Supabase/Ktor exceptions; `core:data` maps them to domain errors.
 */
public interface NotificationRemoteDataSource {

    /** The preferences of the signed-in user; the server materializes the defaults on first read. */
    public suspend fun fetchPreferences(): NotificationPreferencesDto

    /** Stores the preferences and returns the stored row. */
    public suspend fun updatePreferences(preferences: NotificationPreferencesDto): NotificationPreferencesDto

    /** Mutes the conversation until [mutedUntil] (`null` switches its notifications back on). */
    public suspend fun setConversationMuted(conversationId: String, mutedUntil: Instant?)

    /** Registers (or moves) this installation's push target for the signed-in user. */
    public suspend fun registerDevice(platform: String, token: String)

    /** Removes a push target; unknown tokens are ignored by the server. */
    public suspend fun unregisterDevice(token: String)
}
