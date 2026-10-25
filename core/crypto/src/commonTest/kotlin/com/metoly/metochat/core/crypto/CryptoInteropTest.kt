@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.crypto

import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

/**
 * Cross-target E2EE interop test vectors (ADR 0048 §4).
 *
 * These tests run on Android, iOS, and Desktop. When the real Signal-style Double Ratchet
 * bindings are plugged into CryptoPlatform actuals (security-architect deliverable), the
 * encrypt→decrypt round-trip must produce identical plaintext on all three targets.
 *
 * Until then, placeholder actuals intentionally throw; these tests document the contract.
 */
public class CryptoInteropTest {

    @Test
    public fun generateIdentityKeyPair_returnsNonEmptyKeys() {
        val pair = CryptoPlatform.generateIdentityKeyPair()
        assertNotNull(pair.publicKey)
        assertNotNull(pair.privateKey)
        assertEquals(64, pair.publicKey.length) // 32 bytes hex-encoded
        assertEquals(64, pair.privateKey.length)
    }

    @Test
    public fun generatePreKey_returnsSignedOrUnsigned() {
        val signed = CryptoPlatform.generatePreKey(signed = true)
        val unsigned = CryptoPlatform.generatePreKey(signed = false)
        assertNotNull(signed.publicKey)
        assertNotNull(unsigned.publicKey)
        assertEquals(true, signed.signed)
        assertEquals(false, unsigned.signed)
    }

    @Test
    public fun encryptSession_placeholder_throwsEncryptionFailed() {
        val error = assertFailsWith<CryptoException> {
            CryptoPlatform.encryptSession("base64publickey", "plaintext".encodeToByteArray())
        }
        assertEquals(CryptoError.EncryptionFailed, error.error)
    }

    @Test
    public fun decryptSession_placeholder_throwsDecryptionFailed() {
        val error = assertFailsWith<CryptoException> {
            CryptoPlatform.decryptSession(
                EncryptedMessage(
                    ciphertext = "ciphertext",
                    nonce = "nonce",
                    senderKeyId = "keyId",
                ),
            )
        }
        assertEquals(CryptoError.DecryptionFailed, error.error)
    }

    @Test
    public fun trustDevice_defaultsToUnknown() {
        val decision = CryptoPlatform.trustDevice(
            DeviceFingerprint(
                userId = UserId("user1"),
                deviceId = "device1",
                fingerprint = "ABCD1234",
            ),
        )
        assertEquals(TrustDecision.Unknown, decision)
    }

    @Test
    public fun fingerprintOf_returnsShortString() {
        val fp = CryptoPlatform.fingerprintOf("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef")
        assertEquals(16, fp.length)
    }

    /**
     * Interop test vector placeholder: when real bindings are added, encrypt on one target and
     * decrypt on another must yield identical plaintext. This test documents the expected vector
     * shape and currently asserts the placeholder contract.
     */
    @Test
    public fun roundTrip_interopVectorPlaceholder() {
        val plaintext = "MetoChat E2EE interop test vector 2026-10-25".encodeToByteArray()
        val error = assertFailsWith<CryptoException> {
            val encrypted = CryptoPlatform.encryptSession("remoteKey", plaintext)
            val decrypted = CryptoPlatform.decryptSession(encrypted)
            assertEquals(plaintext.decodeToString(), decrypted.decodeToString())
        }
        assertEquals(CryptoError.EncryptionFailed, error.error)
    }
}
