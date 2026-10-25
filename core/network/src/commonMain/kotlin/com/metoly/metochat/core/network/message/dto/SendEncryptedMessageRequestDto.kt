@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.message.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Arguments of `send_encrypted_message` besides the conversation and client ids.
 *
 * All three fields are Base64-encoded ciphertext material produced client-side by
 * [com.metoly.metochat.core.crypto.CryptoPlatform.encryptSession]. The server never sees
 * plaintext.
 */
@Serializable
public data class SendEncryptedMessageRequestDto(
    @SerialName("ciphertext") val ciphertext: String,
    @SerialName("nonce") val nonce: String,
    @SerialName("sender_key_id") val senderKeyId: String,
)
