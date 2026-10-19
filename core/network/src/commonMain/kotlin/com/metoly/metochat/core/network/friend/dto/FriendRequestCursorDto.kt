@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.friend.dto

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/** Keyset position in the incoming requests: requests strictly older than ([sentAt], [requestId]) are requested. */
@Serializable
public data class FriendRequestCursorDto(
    @Serializable(with = InstantIso8601Serializer::class)
    val sentAt: Instant,
    val requestId: String,
)
