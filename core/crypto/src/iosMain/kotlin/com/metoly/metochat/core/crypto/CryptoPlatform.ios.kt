@file:Suppress("RedundantSuppression", "SpellCheckingInspection", "UNUSED_PARAMETER")

package com.metoly.metochat.core.crypto

import com.metoly.metochat.core.model.user.UserId
import kotlin.random.Random

/**
 * iOS actual for [CryptoPlatform].
 *
 * Placeholder: real binding to SignalProtocolKit (Swift) via cinterop is a
 * security-architect + security-appsec-engineer deliverable.
 */
public actual object CryptoPlatform {
    public actual fun generateIdentityKeyPair(): KeyPair =
        KeyPair(publicKey = base64(randomBytes(32)), privateKey = base64(randomBytes(32)))

    public actual fun generatePreKey(signed: Boolean): PreKey =
        PreKey(keyId = Random.nextLong(), publicKey = base64(randomBytes(32)), privateKey = base64(randomBytes(32)), signed = signed)

    public actual fun encryptSession(remotePublicKey: String, plaintext: ByteArray): EncryptedMessage =
        throw CryptoError.EncryptionFailed

    public actual fun decryptSession(ciphertext: EncryptedMessage): ByteArray =
        throw CryptoError.DecryptionFailed

    public actual fun trustDevice(deviceFingerprint: DeviceFingerprint): TrustDecision =
        TrustDecision.Unknown

    public actual fun fingerprintOf(publicKey: String): String = publicKey.take(16)
}

private fun base64(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
private fun randomBytes(n: Int): ByteArray = ByteArray(n) { Random.nextByte() }
