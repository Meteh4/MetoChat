@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Server-authoritative conversation mode; an absent row NEVER permits a plaintext fallback. */
@Serializable
public data class MlsConversationStateDto(
    val enabled: Boolean,
    @SerialName("group_id") val groupId: String,
    val epoch: Long,
    @SerialName("membership_revision") val membershipRevision: Int,
)
