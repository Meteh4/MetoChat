@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.network.e2ee.MlsWireRecipientDto

/** The complete local signed tree and exact independent device receipts. This is a read-only
 * comparison input, NOT send authorization or evidence that the server is up to date. */
internal data class MlsNativeComparisonSnapshot(
    val groupId: String,
    val epoch: Long,
    val membershipRevision: Int,
    val ownDeviceId: String,
    val roster: List<MlsWireRecipientDto>,
    /** Same order as [roster]. The current installation is always false. */
    val checked: List<Boolean>,
)

/** Signed local group snapshot for the MLS roster/epoch send guard and lock indicator.
 * Never infer its signer identities from an untrusted directory or a legacy safety number. */
internal interface MlsNativeIdentityStore {
    suspend fun localComparisonSnapshot(
        ownerId: String, conversationId: String,
    ): MlsNativeComparisonSnapshot = error("MLS comparison snapshot is unavailable")
}
