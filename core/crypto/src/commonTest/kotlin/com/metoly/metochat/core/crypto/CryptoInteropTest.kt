@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.crypto

import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * The E2EE contract (ADR 0048 §4), run on Android, iOS and Desktop.
 *
 * Every test drives two devices through the real protocol — no placeholder, no mock: the identity
 * keys come from the platform provider, and the assertions are the properties the product relies
 * on (a message sealed by one device opens on the other, a tampered one does not, a message sealed
 * for a key the conversation is not pinned to is refused).
 */
public class CryptoInteropTest {

    private suspend fun device(): CryptoPlatform = CryptoPlatform().also { it.ensureIdentity() }

    @Test
    public fun ensureIdentity_isStableAcrossCalls() = runTest {
        val crypto = CryptoPlatform()
        val first = crypto.ensureIdentity()
        val second = crypto.ensureIdentity()
        assertEquals(first, second)
        // 65 raw bytes (0x04 ‖ X ‖ Y) as unpadded Base64url.
        assertEquals(87, first.publicKey.length, "P-256 uncompressed public key")
        assertEquals(32, first.keyId.length)
    }

    @Test
    public fun generateIdentityKeyPair_returnsAP256Pair() {
        val platform = CryptoPlatform()
        val pair = platform.generateIdentityKeyPair()
        assertTrue(pair.publicKey.isNotBlank())
        assertTrue(pair.privateKey.isNotBlank())
        assertNotEquals(pair.publicKey, pair.privateKey)
    }

    @Test
    public fun generatePreKey_returnsSignedOrUnsigned() {
        val platform = CryptoPlatform()
        assertEquals(true, platform.generatePreKey(signed = true).signed)
        assertEquals(false, platform.generatePreKey(signed = false).signed)
    }

    @Test
    public fun encryptThenDecrypt_roundTripsBetweenTwoDevices() = runTest {
        val alice = device()
        val bob = device()
        val bobKey = bob.identityOrNull()!!.publicKey

        val plaintext = "MetoChat E2EE interop test vector 2026-10-26".encodeToByteArray()
        val sealed = alice.encryptSession(bobKey, plaintext)

        // Bob pinned Alice's key when the conversation started, so the sender is expected.
        val opened = bob.decryptSession(sealed, expectedSenderKeys = listOf(alice.identityOrNull()!!.publicKey))
        assertContentEquals(plaintext, opened)
    }

    @Test
    public fun decrypt_isRepeatable() = runTest {
        val alice = device()
        val bob = device()
        val sealed = alice.encryptSession(bob.identityOrNull()!!.publicKey, "again".encodeToByteArray())

        // History is re-rendered and decrypted again; the result must never change.
        val first = bob.decryptSession(sealed)
        val second = bob.decryptSession(sealed)
        assertContentEquals(first, second)
        assertEquals("again", first.decodeToString())
    }

    @Test
    public fun eachMessageUsesAFreshEphemeralKey() = runTest {
        val alice = device()
        val bob = device()
        val bobKey = bob.identityOrNull()!!.publicKey
        val plaintext = "same text".encodeToByteArray()

        val first = alice.encryptSession(bobKey, plaintext)
        val second = alice.encryptSession(bobKey, plaintext)

        assertNotEquals(first.ciphertext, second.ciphertext)
        assertNotEquals(first.nonce, second.nonce)
        assertContentEquals(plaintext, bob.decryptSession(first))
        assertContentEquals(plaintext, bob.decryptSession(second))
    }

    @Test
    public fun decryptFails_whenTheCiphertextIsTamperedWith() = runTest {
        val alice = device()
        val bob = device()
        val sealed = alice.encryptSession(bob.identityOrNull()!!.publicKey, "hello".encodeToByteArray())

        val raw = sealed.ciphertext.encodeToByteArray()
        // Flip the last character of the Base64 payload: the GCM tag no longer matches.
        raw[raw.lastIndex] = if (raw[raw.lastIndex] == 'A'.code.toByte()) 'B'.code.toByte() else 'A'.code.toByte()
        val tampered = sealed.copy(ciphertext = raw.decodeToString())

        val error = assertFailsWith<CryptoException> { bob.decryptSession(tampered) }
        assertEquals(CryptoError.DecryptionFailed, error.error)
    }

    @Test
    public fun decryptRefusesAMessageFromAnUnpinnedKey() = runTest {
        val alice = device()
        val bob = device()
        val mallory = device()
        val sealed = mallory.encryptSession(bob.identityOrNull()!!.publicKey, "trust me".encodeToByteArray())

        val error = assertFailsWith<CryptoException> {
            bob.decryptSession(sealed, expectedSenderKeys = listOf(alice.identityOrNull()!!.publicKey))
        }
        assertEquals(CryptoError.KeyUntrusted, error.error)
    }

    @Test
    public fun encryptFailsWithoutAnIdentity() {
        val platform = CryptoPlatform()
        val error = assertFailsWith<CryptoException> {
            platform.encryptSession("Zm9v", "plaintext".encodeToByteArray())
        }
        assertEquals(CryptoError.KeyNotFound, error.error)
    }

    @Test
    public fun backupRoundTripsOnlyWithTheRightPassword() = runTest {
        val source = device()
        val bundle = source.exportKeyBundle()
        val backup = source.sealBackup("correct horse battery", bundle)

        assertNotEquals(bundle, backup.encryptedKeyBundle)
        assertEquals(bundle, source.openBackup("correct horse battery", backup))

        val wrong = assertFailsWith<CryptoException> { source.openBackup("wrong password", backup) }
        assertEquals(CryptoError.DecryptionFailed, wrong.error)
    }

    @Test
    public fun restoreBringsBackTheIdentity() = runTest {
        val original = device()
        val identity = original.identityOrNull()!!
        val backup = original.sealBackup("backup-password", original.exportKeyBundle())

        // A reinstall: a new device with no identity at all.
        val reinstalled = CryptoPlatform()
        val restored = reinstalled.importKeyBundle(reinstalled.openBackup("backup-password", backup))

        assertEquals(identity.publicKey, restored.publicKey)
        assertEquals(identity.keyId, restored.keyId)

        // A message sealed before the restore still opens on the restored device.
        val peer = device()
        val sealed = peer.encryptSession(identity.publicKey, "history".encodeToByteArray())
        assertEquals("history", reinstalled.decryptSession(sealed).decodeToString())
    }

    @Test
    public fun trustDefaultsToUnknownAndFollowsTheUsersVerification() = runTest {
        val platform = device()
        val fingerprint = DeviceFingerprint(
            userId = UserId("user1"),
            deviceId = "device1",
            fingerprint = platform.fingerprintOf("AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="),
        )

        assertEquals(TrustDecision.Unknown, platform.trustDevice(fingerprint))

        platform.setDeviceTrusted(fingerprint, trusted = true)
        assertEquals(TrustDecision.Trusted, platform.trustDevice(fingerprint))

        platform.setDeviceTrusted(fingerprint, trusted = false)
        assertEquals(TrustDecision.Unknown, platform.trustDevice(fingerprint))
    }

    @Test
    public fun fingerprintOf_isStableAndDistinguishing() = runTest {
        val first = device()
        val second = device()
        val keyA = first.identityOrNull()!!.publicKey
        val keyB = second.identityOrNull()!!.publicKey

        assertEquals(32, first.fingerprintOf(keyA).length)
        assertEquals(first.fingerprintOf(keyA), second.fingerprintOf(keyA))
        assertNotEquals(first.fingerprintOf(keyA), first.fingerprintOf(keyB))
    }
}
