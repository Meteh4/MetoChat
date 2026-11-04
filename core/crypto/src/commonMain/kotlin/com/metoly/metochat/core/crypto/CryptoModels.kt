@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.crypto

import com.metoly.metochat.core.model.user.UserId
import kotlinx.serialization.Serializable

/**
 * This device's E2EE identity: the key pair every message of this device is sealed with, plus the
 * id it is published under (ADR 0048 §2.2).
 *
 * [privateKey] is stored in the device-local [CryptoKeyStore]; the current product does not export
 * it. [publicKey] is published to `device_keys` for legacy E2EE v1 message delivery, and [keyId]
 * is the fingerprint stored in the message row's `sender_key_id`.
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

/** Legacy E2EE v1 peer-scoped trust state; not an MLS signer or product verification badge. */
public sealed interface TrustDecision {
    public data object Trusted : TrustDecision
    public data object Untrusted : TrustDecision
    public data object Unknown : TrustDecision
}

@Serializable
public data class DeviceFingerprint(
    val userId: UserId,
    val deviceId: String,
    /** Legacy peer-scoped safety number; never authenticates an MLS signer. */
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
