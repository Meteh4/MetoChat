@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.message.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Exact canonical fields used by the read-only P03-044 confirmation boundary.
 *
 * These fields are copied from the durable MLS envelope; callers must not rebuild them from the
 * current group epoch or a newly encrypted payload.
 */
@Serializable
public data class ConfirmMlsMessageRequestDto(
    @SerialName("transport") val transport: String,
    @SerialName("group_id") val groupId: String,
    @SerialName("epoch") val epoch: Long,
    @SerialName("message_digest") val messageDigest: String,
)
