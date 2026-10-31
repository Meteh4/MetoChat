@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * One immutable initial Welcome prepared by the native group engine, not by the composer or
 * server. The ratchet, group binding and exact bytes must be committed together in its encrypted
 * native store before publishing. No application message is authorized by publishing a Welcome.
 */
@Serializable
public data class MlsPreparedWelcomeDto(
    @SerialName("conversation_id") val conversationId: String,
    @SerialName("bootstrap_id") val bootstrapId: String,
    @SerialName("sender_device_id") val senderDeviceId: String,
    @SerialName("group_id") val groupId: String,
    @SerialName("membership_revision") val membershipRevision: Int,
    val roster: List<MlsWireRecipientDto>,
    val recipients: List<MlsWelcomeRecipientDto>,
    @SerialName("welcome_wire") val welcomeWire: String,
    @SerialName("wire_version") val wireVersion: Int = 1,
)
