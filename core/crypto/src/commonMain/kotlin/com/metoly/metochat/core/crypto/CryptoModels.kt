@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.crypto

import com.metoly.metochat.core.model.user.UserId
import kotlinx.serialization.Serializable

/**
 * A device installation: identity key pair plus signed / one-time prekeys.
 * Public parts are transported via Supabase; private parts never leave the device.
 */
@Serializable
public data class KeyPair(
    /** Base64-encoded public identity key. */
    val publicKey: String,
    /** Base64-encoded private identity key (device-local only). */
    val privateKey: String,
)

@Serializable
public data class PreKey(
    val keyId: Long,
    val publicKey: String,
    val privateKey: String,
    val signed: Boolean,
)

/**
 * This installation's E2EE account identity: the key pair messages for this account are sealed
 * with, plus this installation's independent id in the directory (ADR 0048 §2.2). Linked devices
 * intentionally share the key pair but use distinct [deviceId] values.
 *
 * [privateKey] never leaves the device — it is stored through [CryptoKeyStore] and only ever
 * travels inside the password-protected [KeyBackup]. [publicKey] is published to `device_keys` so
 * peers can seal messages for this device, and [keyId] — its fingerprint — is what a message row
 * carries as `sender_key_id`.
 */
@Serializable
public data class DeviceIdentity(
    /** Stable random id of this installation; `device_keys.device_id`. */
    val deviceId: String,
    /** Base64 (URL-safe, unpadded) P-256 public key, uncompressed. */
    val publicKey: String,
    /** Base64 (URL-safe, unpadded) private scalar. Device-local only. */
    val privateKey: String,
    /** Fingerprint of [publicKey]; 32 upper-case hex characters. */
    val keyId: String,
    /** When the identity was created. */
    val createdAt: String,
)

/**
 * Result of [CryptoPlatform.encryptSession]: ciphertext plus the nonce / key metadata
 * needed by the receiver to decrypt. All fields travel to Supabase as Base64.
 */
@Serializable
public data class EncryptedMessage(
    /** Base64-encoded ciphertext: the sealed payload plus its key header (ADR 0048). */
    val ciphertext: String,
    /** Base64-encoded AES-GCM IV (12 bytes); also the HKDF salt of the message key. */
    val nonce: String,
    /** Base64-encoded sender identity public key fingerprint for session lookup. */
    val senderKeyId: String,
)

/**
 * Trust decision for a remote device. [Trusted] / [Untrusted] / [Unknown] map to
 * verification badges shown in the conversation header (per UX decision).
 */
public sealed interface TrustDecision {
    public data object Trusted : TrustDecision
    public data object Untrusted : TrustDecision
    public data object Unknown : TrustDecision
}

@Serializable
public data class DeviceFingerprint(
    val userId: UserId,
    val deviceId: String,
    /** Short safety number / fingerprint string shown to users for manual verification. */
    val fingerprint: String,
)

/**
 * Thrown by [CryptoPlatform] implementations; the only way to surface a [CryptoError], since the
 * sealed interface itself cannot be thrown. Callers map [error] back to a domain error.
 */
public class CryptoException(public val error: CryptoError) : IllegalStateException("crypto error: $error")

/**
 * Errors raised by [CryptoPlatform]. Mapped to domain `E2EE*` error codes in core:domain.
 */
public sealed interface CryptoError {
    public data object KeyNotFound : CryptoError
    public data object KeyUntrusted : CryptoError
    public data object DecryptionFailed : CryptoError
    public data object EncryptionFailed : CryptoError
    public data object SessionMissing : CryptoError
    public data class Unexpected(val throwable: Throwable) : CryptoError
}
