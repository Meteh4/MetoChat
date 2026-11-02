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
    /** Frozen server epoch roster. A missing value (old relay) blocks membership publication;
     * native SQLCipher pins and signed MLS tree remain the actual membership validators. */
    val roster: List<MlsWireRecipientDto> = emptyList(),
    /** True even before an author has published its reserved changed-roster Commit. Production
     * transport REQUIRES this field; the default keeps synthetic coordinator fixtures explicit. */
    @SerialName("transition_pending") val transitionPending: Boolean = false,
)
