@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.crypto

/**
 * Signal-style Double Ratchet boundary for MetoChat E2EE.
 *
 * This module does NOT implement cryptography itself. It wraps one audited library per KMP
 * target (libsignal-protocol-java on Android/JVM, SignalProtocolKit on iOS) behind a small,
  * reviewable interface. The real library binding is a security-architect /
 * security-appsec-engineer deliverable; the placeholder actuals below are intentionally
 * non-functional and exist to compile the multiplatform boundary.
 *
 * All ciphertext/nonce/key material is [ByteArray] internally and Base64-encoded at the
 * storage/RPC boundary per PROJECT_RULES.md R-DC-6.
 */
public expect object CryptoPlatform {

    /** Generates a fresh identity key pair for this installation (device). */
    public fun generateIdentityKeyPair(): KeyPair

    /** Generates a signed or one-time prekey for session setup. */
    public fun generatePreKey(signed: Boolean): PreKey

    /**
     * Encrypts [plaintext] for [remotePublicKey] (Base64) using a fresh Double Ratchet session.
     * Returns ciphertext + nonce + sender key id.
     */
    public fun encryptSession(remotePublicKey: String, plaintext: ByteArray): EncryptedMessage

    /**
     * Decrypts [ciphertext] received from a peer. Throws [CryptoError.DecryptionFailed] on
     * corruption, [CryptoError.SessionMissing] when no session exists yet.
     */
    public fun decryptSession(ciphertext: EncryptedMessage): ByteArray

    /**
     * Returns the trust decision for [deviceFingerprint]. TOFU default: first sighting is
     * [TrustDecision.Unknown]; [TrustDecision.Trusted] after explicit user verification.
     */
    public fun trustDevice(deviceFingerprint: DeviceFingerprint): TrustDecision

    /** Fingerprint string for a stored device key, used in safety-number comparison UI. */
    public fun fingerprintOf(publicKey: String): String
}
