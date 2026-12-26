@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.friend.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Postgres enum `public.friendship_status`. */
@Serializable
public enum class FriendshipStatusDto {
    @SerialName("pending")
    Pending,

    @SerialName("accepted")
    Accepted,

    @SerialName("declined")
    Declined,
}
