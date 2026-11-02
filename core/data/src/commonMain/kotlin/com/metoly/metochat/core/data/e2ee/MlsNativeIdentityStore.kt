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

/** A signer fingerprint from THIS owner's reopened SQLCipher store and signed MLS tree.
 * It must not be inferred from a server directory response, legacy safety number or Room row. */
internal data class MlsNativeIdentityCode(
    val userId: String,
    val deviceId: String,
    val comparisonCode: String,
    val independentlyChecked: Boolean,
    val isCurrentInstallation: Boolean,
)

/** Out-of-band MLS device comparison; completely separate from first-observed directory pins. */
internal interface MlsNativeIdentityStore {
    suspend fun ownDeviceCode(ownerId: String): MlsNativeIdentityCode =
        error("MLS device comparison is unavailable")
    suspend fun groupDeviceCodes(ownerId: String, conversationId: String): List<MlsNativeIdentityCode> =
        error("MLS device comparison is unavailable")
    suspend fun localComparisonSnapshot(
        ownerId: String, conversationId: String,
    ): MlsNativeComparisonSnapshot = error("MLS comparison snapshot is unavailable")
    suspend fun compareGroupDeviceCode(
        ownerId: String, conversationId: String, userId: String, deviceId: String, code: String,
    ): Boolean = error("MLS device comparison is unavailable")
    suspend fun revokeGroupDeviceCode(
        ownerId: String, conversationId: String, userId: String, deviceId: String,
    ) { error("MLS device comparison is unavailable") }
}
