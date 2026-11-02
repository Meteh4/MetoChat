@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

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
    suspend fun compareGroupDeviceCode(
        ownerId: String, conversationId: String, userId: String, deviceId: String, code: String,
    ): Boolean = error("MLS device comparison is unavailable")
    suspend fun revokeGroupDeviceCode(
        ownerId: String, conversationId: String, userId: String, deviceId: String,
    ) { error("MLS device comparison is unavailable") }
}
