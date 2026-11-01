@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import kotlin.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Published initial Welcome metadata. These bytes alone do not attest a valid MLS group. */
@Serializable
public data class MlsInitialWelcomeDto(
    @SerialName("conversation_id") val conversationId: String,
    @SerialName("bootstrap_id") val bootstrapId: String,
    @SerialName("sender_id") val senderId: String,
    @SerialName("sender_device_id") val senderDeviceId: String,
    @SerialName("group_id") val groupId: String,
    val epoch: Long,
    @SerialName("membership_revision") val membershipRevision: Int,
    val roster: List<MlsWireRecipientDto>,
    val recipients: List<MlsWelcomeRecipientDto>,
    @SerialName("welcome_wire") val welcomeWire: String,
    @SerialName("wire_version") val wireVersion: Int,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("created_at") val createdAt: Instant,
)
