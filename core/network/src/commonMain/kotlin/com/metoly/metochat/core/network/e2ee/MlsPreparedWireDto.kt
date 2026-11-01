@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The EXACT previously prepared MLS application wire. The local ratchet, outbox and encrypted
 * history must have committed atomically in a protected native store BEFORE its RPC is called.
 * An application draft or plaintext Room outbox must never construct this transport request.
 */
@Serializable
public data class MlsPreparedWireDto(
    @SerialName("conversation_id") val conversationId: String,
    @SerialName("client_id") val clientId: String,
    @SerialName("sender_device_id") val senderDeviceId: String,
    @SerialName("group_id") val groupId: String,
    val epoch: Long,
    @SerialName("membership_revision") val membershipRevision: Int,
    @SerialName("wire_version") val wireVersion: Int,
    val roster: List<MlsWireRecipientDto>,
    val wire: String,
)
