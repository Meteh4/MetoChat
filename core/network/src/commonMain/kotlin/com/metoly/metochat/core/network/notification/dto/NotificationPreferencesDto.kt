@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.notification.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** One row of `public.notification_preferences` (returned by the get/set RPCs). */
@Serializable
public data class NotificationPreferencesDto(
    @SerialName("messages_enabled") val messagesEnabled: Boolean = true,
    @SerialName("groups_enabled") val groupsEnabled: Boolean = true,
    @SerialName("friend_requests_enabled") val friendRequestsEnabled: Boolean = true,
    @SerialName("preview_enabled") val previewEnabled: Boolean = true,
    @SerialName("mentions_enabled") val mentionsEnabled: Boolean = true,
)
