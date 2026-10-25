@file:Suppress("RedundantSuppression", "SpellCheckingInspection", "UNUSED_PARAMETER")

package com.metoly.metochat.core.crypto

/**
 * iOS actual for [CryptoPlatform].
 *
 * Placeholder: real binding to SignalProtocolKit (Swift) via cinterop is a
 * security-architect + security-appsec-engineer deliverable.
 */
public actual object CryptoPlatform {
    public actual fun generateIdentityKeyPair(): KeyPair =
        KeyPair(publicKey = PlaceholderBytes.hex(PlaceholderBytes.random(32)), privateKey = PlaceholderBytes.hex(PlaceholderBytes.random(32)))

    public actual fun generatePreKey(signed: Boolean): PreKey =
        PreKey(keyId = PlaceholderBytes.random(8).fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xFF) }, publicKey = PlaceholderBytes.hex(PlaceholderBytes.random(32)), privateKey = PlaceholderBytes.hex(PlaceholderBytes.random(32)), signed = signed)

    public actual fun encryptSession(remotePublicKey: String, plaintext: ByteArray): EncryptedMessage =
        throw CryptoException(CryptoError.EncryptionFailed)

    public actual fun decryptSession(ciphertext: EncryptedMessage): ByteArray =
        throw CryptoException(CryptoError.DecryptionFailed)

    public actual fun trustDevice(deviceFingerprint: DeviceFingerprint): TrustDecision =
        TrustDecision.Unknown

    public actual fun fingerprintOf(publicKey: String): String = publicKey.take(16)
}

