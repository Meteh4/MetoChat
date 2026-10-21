@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.presence.dto

import kotlin.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
public data class MyPresenceSettingsDto(
    @SerialName("visibility")
    val visibility: String,
    @SerialName("last_seen_at")
    val lastSeenAt: Instant? = null,
    @SerialName("server_now")
    val serverNow: Instant? = null,
)

@Serializable
public data class PeerPresenceDto(
    @SerialName("user_id")
    val userId: String,
    @SerialName("is_online")
    val isOnline: Boolean = false,
    @SerialName("last_seen_at")
    val lastSeenAt: Instant? = null,
    @SerialName("lease_expires_at")
    val leaseExpiresAt: Instant? = null,
    @SerialName("server_now")
    val serverNow: Instant? = null,
)

@Serializable
internal data class HeartbeatPresenceParams(
    @SerialName("p_ttl_seconds")
    val ttlSeconds: Int,
    @SerialName("p_client_id")
    val clientId: String,
)

@Serializable
internal data class DisconnectPresenceParams(
    @SerialName("p_client_id")
    val clientId: String? = null,
)

@Serializable
internal data class SetPresenceVisibilityParams(
    @SerialName("p_visibility")
    val visibility: String,
)

@Serializable
internal data class GetPeerPresenceParams(
    @SerialName("p_user_ids")
    val userIds: List<String>,
)
