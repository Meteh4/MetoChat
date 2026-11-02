@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import kotlin.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Opaque server wire. Native OpenMLS must authenticate it before any content is displayed. */
@Serializable
public data class MlsApplicationMessageDto(
    val id: String,
    @SerialName("conversation_id") val conversationId: String,
    @SerialName("sender_id") val senderId: String,
    @SerialName("sender_device_id") val senderDeviceId: String,
    @SerialName("client_id") val clientId: String,
    @SerialName("group_id") val groupId: String,
    val epoch: Long,
    @SerialName("membership_revision") val membershipRevision: Int,
    @SerialName("wire_version") val wireVersion: Int,
    val wire: String,
    val roster: List<MlsWireRecipientDto>,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("created_at") val createdAt: Instant,
    /** Committed send order, not display time. Assigned under the conversation write lock. */
    @SerialName("delivery_order") val deliveryOrder: Long,
    /** Immutable server role at insertion, NOT present in the MLS wire or identity proof.
     * Old/missing metadata cannot authorize a protected group title. */
    @SerialName("sender_was_group_admin") val senderWasGroupAdmin: Boolean = false,
)
