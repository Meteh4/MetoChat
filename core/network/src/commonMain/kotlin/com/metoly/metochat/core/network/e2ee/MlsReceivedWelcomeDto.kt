@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import kotlin.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Untrusted recipient-specific Welcome and its own claimed KeyPackage ref. Native must check
 * the signed MLS group, exact members, every package ref, local key and conversation binding
 * against independently pinned installation keys before any receipt or UI update.
 */
@Serializable
public data class MlsReceivedWelcomeDto(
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
    @SerialName("package_ref") val packageRef: String,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("created_at") val createdAt: Instant,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("acknowledged_at") val acknowledgedAt: Instant? = null,
)
