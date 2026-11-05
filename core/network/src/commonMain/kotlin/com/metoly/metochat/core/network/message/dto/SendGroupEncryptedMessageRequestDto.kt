@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.message.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Arguments of `send_group_encrypted_message` besides the conversation and client ids (ADR 0057).
 *
 * [epoch] is the membership epoch the sender key belongs to and [signature] is the independent
 * ECDSA signature over the group/epoch/sender/client/ciphertext/nonce context. The server checks
 * the epoch under a row lock and refuses a stale one; it cannot verify content, and the recipient
 * still has to verify the sender's key and signature on the device.
 *
 * @property kind the same content shape a plaintext send would carry; a sealed row is otherwise
 *   invisible to the chat list and to notifications.
 * @property replyToId the server-visible id of the quoted message; the preview is sealed inside
 *   the signed ciphertext and never travels in this RPC as plaintext.
 */
@Serializable
public data class SendGroupEncryptedMessageRequestDto(
    @SerialName("ciphertext") val ciphertext: String,
    @SerialName("nonce") val nonce: String,
    @SerialName("sender_key_id") val senderKeyId: String,
    @SerialName("signature") val signature: String,
    @SerialName("epoch") val epoch: Long,
    @SerialName("kind") val kind: String = MessageKindDto.TEXT,
    @SerialName("reply_to_id") val replyToId: String? = null,
)
