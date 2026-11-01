@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * One UNTRUSTED directory row. A participant without a live session has a null device ID;
 * an active session with no enrolled MLS key may have a device ID but has a null signing key.
 * Neither row may be dropped when building an MLS group. The credential is the required UTF-8
 * MLS credential identity, not independent proof that this is the right person.
 */
@Serializable
public data class MlsDeviceDirectoryRowDto(
    @SerialName("user_id") val userId: String,
    val revision: Long,
    @SerialName("device_id") val deviceId: String?,
    @SerialName("signature_key") val signatureKey: String?,
    @SerialName("credential_identity") val credentialIdentity: String?,
    @SerialName("membership_revision") val membershipRevision: Int,
)

/** Public MLS KeyPackage bytes and their reference. Both must be validated by the native engine. */
@Serializable
public data class MlsKeyPackageWriteDto(
    @SerialName("package_ref") val packageRef: String,
    @SerialName("key_package") val keyPackage: String,
    @SerialName("expires_at") val expiresAt: String,
)

/**
 * A single-use package claimed from the relay. Neither the signature nor the package-reference
 * hash has been verified by the server; NEVER add its key to a group without native validation and
 * an authenticated local pin for the target device.
 */
@Serializable
public data class MlsClaimedKeyPackageDto(
    @SerialName("package_ref") val packageRef: String,
    @SerialName("key_package") val keyPackage: String,
    @SerialName("expires_at") val expiresAt: String,
    @SerialName("signature_key") val signatureKey: String,
    @SerialName("credential_identity") val credentialIdentity: String,
    val revision: Long,
)

/**
 * ADR 0058 device directory and asynchronous MLS KeyPackage transport. No MLS send path uses this
 * yet. RPCs throw on missing keys, changed revisions, expired/exhausted packages or auth failures;
 * callers must stop sending, never fall back to a previous plaintext or unverified-key protocol.
 */
public interface MlsKeyPackageRemoteDataSource {
    /** Register this installation's immutable Ed25519 signing key after device-session registration. */
    public suspend fun registerDevice(deviceId: String, signatureKey: String): Long

    /** All participants, including those with no live device. A network failure is not an empty roster. */
    public suspend fun fetchDirectory(conversationId: String): List<MlsDeviceDirectoryRowDto>

    /** Publish at most 25 distinct, canonical, expiring packages in one call. */
    public suspend fun publishPackages(deviceId: String, packages: List<MlsKeyPackageWriteDto>)

    /** Current, live installation's unclaimed and unexpired packages only. This number may
     * change immediately after the RPC; publication must still obey the server's hard quota. */
    public suspend fun availablePackageCount(deviceId: String): Int

    /** Exact public ref/wire/expiry rows already accepted for THIS authenticated installation,
     * even if a recipient has since claimed them. Never an independent proof of identity. */
    public suspend fun confirmPublished(deviceId: String, packages: List<MlsKeyPackageWriteDto>): List<String>

    /** Consume one fresh package for an EXACT previously pinned recipient key and revision. */
    public suspend fun claimPackage(
        senderDeviceId: String,
        conversationId: String,
        recipientUserId: String,
        recipientDeviceId: String,
        expectedRevision: Long,
        expectedSignatureKey: String,
    ): MlsClaimedKeyPackageDto

    /** Revocation is monotonic; caller must separately remove the MLS member and rotate the epoch. */
    public suspend fun revokeDevice(deviceId: String): Long
}
