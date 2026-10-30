@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.message.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
public data class EncryptedPollBallotDto(
    @SerialName("message_id") val messageId: String,
    @SerialName("voter_id") val voterId: String,
    val ciphertext: String,
    val nonce: String,
    @SerialName("sender_key_id") val senderKeyId: String,
    /** Independent group signature over the ballot (ADR 0057); `null` for a direct ballot. */
    val signature: String? = null,
    /** The membership epoch of the voter's group key; `null` for a direct ballot. */
    @SerialName("group_epoch") val groupEpoch: Int? = null,
)
