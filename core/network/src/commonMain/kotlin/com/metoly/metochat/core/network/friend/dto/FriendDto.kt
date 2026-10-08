package com.metoly.metochat.core.network.friend.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Row returned by the `get_friends()` RPC. */
@Serializable
public data class FriendDto(
    @SerialName("user_id") val userId: String,
    @SerialName("username") val username: String,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null,
)
