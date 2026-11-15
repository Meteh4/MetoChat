@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.message.dto

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import kotlin.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The opaque canonical acceptance row returned by the MLS commit/confirmation RPCs.
 *
 * This is deliberately not [MessageDto]: the P03 ledger is an authenticated internal acceptance
 * boundary and does not expose or replace the public message row. The client uses every binding
 * below when deciding whether a previously submitted transport can be considered confirmed.
 */
@Serializable
public data class MlsMessageConfirmationDto(
    @SerialName("id") val id: String,
    @SerialName("conversation_id") val conversationId: String,
    @SerialName("sender_id") val senderId: String,
    @SerialName("group_id") val groupId: String,
    @SerialName("epoch") val epoch: Long,
    @SerialName("client_id") val clientId: String,
    @SerialName("mls_transport") val transport: String,
    @SerialName("mls_message_digest") val messageDigest: String,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("accepted_at") val acceptedAt: Instant,
)
