@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.message.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Opaque MLS transport submitted after the local provider-state/outbox commit.
 *
 * The transport is a Base64url encoded `MlsTransportEnvelope`; the server validates that its
 * canonical client ID, Group ID, epoch, and message digest agree with the explicit binding fields
 * before storing it. It never treats the transport as legacy ciphertext. The reply id is routing
 * metadata only — reply content remains inside the MLS application plaintext.
 */
@Serializable
public data class SendMlsMessageRequestDto(
    @SerialName("transport") val transport: String,
    /** Canonical Base64url bytes of the MLS GroupId carried by [transport]. */
    @SerialName("group_id") val groupId: String,
    /** The exact MLS epoch that produced the serialized application message. */
    @SerialName("epoch") val epoch: Long,
    /** Canonical Base64url SHA-256 of the serialized MLS message bytes. */
    @SerialName("message_digest") val messageDigest: String,
    @SerialName("kind") val kind: String = MessageKindDto.TEXT,
    @SerialName("reply_to_id") val replyToId: String? = null,
)
