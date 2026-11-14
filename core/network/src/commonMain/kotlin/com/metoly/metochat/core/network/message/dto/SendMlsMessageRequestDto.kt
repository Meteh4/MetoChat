@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.message.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Opaque MLS transport submitted after the local provider-state/outbox commit.
 *
 * The transport is a Base64url encoded `MlsTransportEnvelope`; the server stores it without
 * decoding or treating it as legacy ciphertext. The reply id is routing metadata only — reply
 * content remains inside the MLS application plaintext.
 */
@Serializable
public data class SendMlsMessageRequestDto(
    @SerialName("transport") val transport: String,
    @SerialName("kind") val kind: String = MessageKindDto.TEXT,
    @SerialName("reply_to_id") val replyToId: String? = null,
)
