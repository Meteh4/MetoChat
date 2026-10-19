@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.conversation.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A profile and role included in a group-conversation RPC response. */
@Serializable
public data class ConversationParticipantDto(
    @SerialName("user_id") val userId: String,
    val username: String,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    val role: String,
)
