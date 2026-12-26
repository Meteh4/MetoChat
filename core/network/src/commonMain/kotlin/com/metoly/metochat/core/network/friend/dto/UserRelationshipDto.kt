@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.friend.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Row returned by the `get_user_relationship(p_user_id)` RPC (ADR 0029).
 *
 * @property friendshipStatus the friendship between the two users; `null` when there is none.
 * @property requestedByMe whether the signed-in user sent the pending request; `null` without one.
 * @property requestId the pending request, for answering it; `null` unless one is pending.
 * @property blockedByMe whether the signed-in user has blocked the other.
 */
@Serializable
public data class UserRelationshipDto(
    @SerialName("friendship_status") val friendshipStatus: FriendshipStatusDto? = null,
    @SerialName("requested_by_me") val requestedByMe: Boolean? = null,
    @SerialName("request_id") val requestId: String? = null,
    @SerialName("blocked_by_me") val blockedByMe: Boolean = false,
)
