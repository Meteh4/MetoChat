@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.conversation.dto

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import kotlin.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * A profile, role and read cursor included in a group-conversation RPC response. An older server
 * omits `last_read_at`, which decodes to `null` (no member is shown as having read).
 */
@Serializable
public data class ConversationParticipantDto(
    @SerialName("user_id") val userId: String,
    val username: String,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    val role: String,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("last_read_at") val lastReadAt: Instant? = null,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("joined_at") val joinedAt: Instant? = null,
    /** Enriched from the membership-scoped MLS cursor RPC, never inferred from last_read_at. */
    @Transient val mlsReadDeliveryOrder: Long? = null,
    @Transient val mlsJoinDeliveryOrder: Long? = null,
)
