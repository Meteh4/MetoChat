@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.friend.dto

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import kotlin.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Row returned by the `get_incoming_friend_requests(...)` RPC. */
@Serializable
public data class FriendRequestDto(
    @SerialName("request_id") val requestId: String,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("sent_at") val sentAt: Instant,
    @SerialName("user_id") val userId: String,
    @SerialName("username") val username: String,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null,
)
