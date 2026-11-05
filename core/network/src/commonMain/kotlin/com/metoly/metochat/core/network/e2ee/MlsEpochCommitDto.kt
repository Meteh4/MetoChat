@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import kotlin.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Native-durable, immutable outbox attempt. Kotlin MUST NOT synthesize a second MLS Commit
 * after an uncertain publish response. The native store must verify this is a transition from
 * its exact previous epoch, with no pending application outbox and no unverified device keys. */
@Serializable
public data class MlsPreparedEpochCommitDto(
    @SerialName("conversation_id") val conversationId: String,
    @SerialName("commit_id") val commitId: String,
    @SerialName("sender_device_id") val senderDeviceId: String,
    @SerialName("from_epoch") val fromEpoch: Long,
    @SerialName("group_id") val groupId: String,
    @SerialName("membership_revision") val membershipRevision: Int,
    val roster: List<MlsWireRecipientDto>,
    /** Old state is included for local retry comparison. The relay independently freezes its
     * own previous state and will reject any mismatch; these fields are not sent as authority. */
    @SerialName("from_membership_revision") val fromMembershipRevision: Int = membershipRevision,
    @SerialName("from_roster") val fromRoster: List<MlsWireRecipientDto> = roster,
    @SerialName("commit_wire") val commitWire: String,
    @SerialName("welcome_recipients") val welcomeRecipients: List<MlsWelcomeRecipientDto> = emptyList(),
    @SerialName("welcome_wire") val welcomeWire: String? = null,
    @SerialName("wire_version") val wireVersion: Int = 1,
)

/** Exact server publication receipt, never proof that any member verified the MLS Commit. */
@Serializable
public data class MlsEpochCommitDto(
    @SerialName("conversation_id") val conversationId: String,
    @SerialName("commit_id") val commitId: String,
    @SerialName("sender_id") val senderId: String,
    @SerialName("sender_device_id") val senderDeviceId: String,
    @SerialName("group_id") val groupId: String,
    @SerialName("from_epoch") val fromEpoch: Long,
    @SerialName("to_epoch") val toEpoch: Long,
    @SerialName("from_membership_revision") val fromMembershipRevision: Int,
    @SerialName("to_membership_revision") val toMembershipRevision: Int,
    @SerialName("from_roster") val fromRoster: List<MlsWireRecipientDto>,
    @SerialName("to_roster") val toRoster: List<MlsWireRecipientDto>,
    @SerialName("wire_version") val wireVersion: Int,
    @SerialName("commit_wire") val commitWire: String,
    @SerialName("welcome_wire") val welcomeWire: String?,
    @SerialName("welcome_recipients") val welcomeRecipients: List<MlsWelcomeRecipientDto>,
    @SerialName("delivery_order") val deliveryOrder: Long,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("created_at") val createdAt: Instant,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("activated_at") val activatedAt: Instant? = null,
)

/** Target-only Welcome. A receiver must authenticate the exact native group, KeyPackage,
 * sender and pins BEFORE storing its successor-epoch group and acknowledging the receipt. */
@Serializable
public data class MlsEpochWelcomeDto(
    @SerialName("conversation_id") val conversationId: String,
    @SerialName("commit_id") val commitId: String,
    @SerialName("sender_id") val senderId: String,
    @SerialName("sender_device_id") val senderDeviceId: String,
    @SerialName("group_id") val groupId: String,
    @SerialName("from_epoch") val fromEpoch: Long,
    @SerialName("to_epoch") val toEpoch: Long,
    @SerialName("from_membership_revision") val fromMembershipRevision: Int,
    @SerialName("to_membership_revision") val toMembershipRevision: Int,
    @SerialName("from_roster") val fromRoster: List<MlsWireRecipientDto>,
    @SerialName("to_roster") val toRoster: List<MlsWireRecipientDto>,
    @SerialName("welcome_wire") val welcomeWire: String,
    @SerialName("wire_version") val wireVersion: Int,
    @SerialName("package_ref") val packageRef: String,
    @SerialName("delivery_order") val deliveryOrder: Long,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("created_at") val createdAt: Instant,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("acknowledged_at") val acknowledgedAt: Instant? = null,
)

/** No Welcome bytes or package references are exposed through the general ordered feed. */
@Serializable
public data class MlsEpochCommitEventDto(
    @SerialName("conversation_id") val conversationId: String,
    @SerialName("commit_id") val commitId: String,
    @SerialName("sender_id") val senderId: String,
    @SerialName("sender_device_id") val senderDeviceId: String,
    @SerialName("group_id") val groupId: String,
    @SerialName("from_epoch") val fromEpoch: Long,
    @SerialName("to_epoch") val toEpoch: Long,
    @SerialName("from_membership_revision") val fromMembershipRevision: Int,
    @SerialName("to_membership_revision") val toMembershipRevision: Int,
    @SerialName("from_roster") val fromRoster: List<MlsWireRecipientDto>,
    @SerialName("to_roster") val toRoster: List<MlsWireRecipientDto>,
    @SerialName("commit_wire") val commitWire: String,
    @SerialName("wire_version") val wireVersion: Int,
    @SerialName("delivery_order") val deliveryOrder: Long,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("created_at") val createdAt: Instant,
)

/** Routing-only hint for a retained installation with an unacknowledged Commit. The actual
 * signed wire must be fetched from the ordered feed and authenticated natively BEFORE ACK. */
@Serializable
public data class MlsPendingCommitInboxDto(
    @SerialName("conversation_id") val conversationId: String,
    @SerialName("commit_id") val commitId: String,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("created_at") val createdAt: Instant,
    @SerialName("delivery_order") val deliveryOrder: Long,
)

/** An ACKed target's still-pending Commit ID, never a Welcome or native join proof. Older
 * clients may have already cleared their local ACK retry before the author could activate. */
@Serializable
public data class MlsAckedTargetActivationHintDto(
    @SerialName("conversation_id") val conversationId: String,
    @SerialName("commit_id") val commitId: String,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("created_at") val createdAt: Instant,
)

/** A single delivery-order sequence shared by application wires and Commits. The native
 * receive cursor is advanced only by an authenticated, durable application/Commit transition. */
@Serializable
public data class MlsEpochEventDto(
    @SerialName("event_type") val eventType: String,
    @SerialName("delivery_order") val deliveryOrder: Long,
    @SerialName("application_message") val applicationMessage: MlsApplicationMessageDto? = null,
    @SerialName("epoch_commit") val epochCommit: MlsEpochCommitEventDto? = null,
)
