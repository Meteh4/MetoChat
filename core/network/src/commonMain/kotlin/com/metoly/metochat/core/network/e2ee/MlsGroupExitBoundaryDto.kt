package com.metoly.metochat.core.network.e2ee

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Own session-bound server membership revoke boundary, returned only for this device's exact
 * still-pending successor Welcome. It is not an MLS proof, a key or a send authorization. */
@Serializable
public data class MlsGroupExitBoundaryDto(
    @SerialName("from_epoch") public val fromEpoch: Long,
    @SerialName("from_membership_revision") public val fromMembershipRevision: Int,
)
