@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.core.domain.device

import kotlinx.serialization.Serializable

/** Locally observed, independently pinned same-epoch disagreement; this is evidence of suspicion, not proof of a malicious server. */
@Serializable
public data class MlsForkIncident(
    public val conversationId: String,
    public val epoch: Long,
    public val divergentPeerCount: Int,
    public val detectedAtMillis: Long,
)
