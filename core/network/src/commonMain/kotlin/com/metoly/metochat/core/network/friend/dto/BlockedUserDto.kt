@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.friend.dto

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import kotlin.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A row of `public.get_blocked_users(...)` (`20261109120000_blocked_users_list.sql`).
 *
 * `@Serializable` is mandatory: `decodeList<T>()` resolves `serializer(typeOf<T>())`, which has no
 * reflection fallback on Kotlin/Native (R-DC-1). The RPC joins `profiles`, so every field but the
 * nullable profile columns is always present; re-blocking sets `created_at = now()`, so [blockedAt]
 * is always the moment of the current block.
 */
@Serializable
public data class BlockedUserDto(
    @SerialName("user_id") val userId: String,
    @SerialName("username") val username: String,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("created_at") val blockedAt: Instant,
)
