@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import com.metoly.metochat.core.crypto.EncryptedMessage
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The encrypted response returned by `consume_device_link_request`. */
@Serializable
internal data class DeviceLinkEnvelopeDto(
    val ciphertext: String,
    val nonce: String,
    @SerialName("sender_key_id") val senderKeyId: String,
)

/** Maps the PostgREST DTO into the crypto boundary without leaking Supabase names to domain code. */
internal fun DeviceLinkEnvelopeDto.toDomain(): EncryptedMessage = EncryptedMessage(
    ciphertext = ciphertext,
    nonce = nonce,
    senderKeyId = senderKeyId,
)
