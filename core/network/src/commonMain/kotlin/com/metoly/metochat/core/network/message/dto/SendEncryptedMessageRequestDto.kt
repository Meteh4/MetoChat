@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.message.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Arguments of `send_encrypted_message` besides the conversation and client ids.
 *
 * The ciphertext fields are Base64-encoded material produced client-side by
 * [com.metoly.metochat.core.crypto.CryptoPlatform.encryptSession]. The server never sees
 * plaintext.
 *
 * @property kind a [MessageKindDto] value, the same one the plaintext send would carry. The row's
 *   content stays unreadable, but this column is what names the message while it is still sealed:
 *   a notification says "Photo" instead of a generic line, and the chat list can pick its icon.
 *   It leaks the *shape* of a message, never its content — the same trade the `kind` of a plaintext
 *   row already makes, and the recipient's app renders from the decrypted content regardless.
 * @property replyToId only the quoted message's id is visible to the server. Its preview is sealed
 *   inside the ciphertext, not included in the RPC parameters.
 */
@Serializable
public data class SendEncryptedMessageRequestDto(
    @SerialName("ciphertext") val ciphertext: String,
    @SerialName("nonce") val nonce: String,
    @SerialName("sender_key_id") val senderKeyId: String,
    @SerialName("kind") val kind: String = MessageKindDto.TEXT,
    @SerialName("reply_to_id") val replyToId: String? = null,
)
