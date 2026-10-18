@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.friend

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import com.metoly.metochat.core.model.user.UserProfile
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/** A pending friend request addressed to the signed-in user. */
@Serializable
public data class FriendRequest(
    val id: FriendRequestId,
    val requester: UserProfile,
    @Serializable(with = InstantIso8601Serializer::class)
    val sentAt: Instant,
)
