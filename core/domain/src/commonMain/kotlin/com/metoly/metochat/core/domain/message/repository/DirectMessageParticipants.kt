@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.repository

import com.metoly.metochat.core.model.user.UserId
import kotlinx.serialization.Serializable

/** Locally owned account and the peer recorded for one direct E2EE conversation. */
@Serializable
public data class DirectMessageParticipants(
    val self: UserId,
    val peer: UserId,
)
