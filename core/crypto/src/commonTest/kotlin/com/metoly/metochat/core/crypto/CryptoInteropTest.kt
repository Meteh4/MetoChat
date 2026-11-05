@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.crypto

import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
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
    public fun differentInstallationsCreateIndependentIdentities() = runTest {
        val first = device().identityOrNull()!!
        val second = device().identityOrNull()!!

        assertNotEquals(first.deviceId, second.deviceId)
        assertNotEquals(first.publicKey, second.publicKey)
        assertNotEquals(first.keyId, second.keyId)
    }

    /**
     * The whole point of a safety number is that both people read out the *same* string; a key
     * substituted by the server has to make them differ (ADR 0048 §2.2).
     */
    @Test
    public fun safetyNumber_isTheSameOnBothSidesAndFollowsTheKeys() = runTest {
        val alice = device()
        val bob = device()
        val aliceKey = alice.identityOrNull()!!.publicKey
        val bobKey = bob.identityOrNull()!!.publicKey

        val onAliceScreen = alice.safetyNumberOf(bobKey)
        val onBobsScreen = bob.safetyNumberOf(aliceKey)
        assertEquals(onAliceScreen, onBobsScreen)
        assertEquals(32, onAliceScreen!!.length, "the number is 32 hex characters")

        // Another device in the middle, or the peer's own number compared with itself, is a
        // different string: a comparison that matches means these two keys and no others.
        val mallory = device()
        assertNotEquals(onAliceScreen, alice.safetyNumberOf(mallory.identityOrNull()!!.publicKey))
        assertNotEquals(onAliceScreen, alice.safetyNumberOf(aliceKey))

        // A damaged key (or a device that has not made its identity yet) has no number at all.
        assertNull(CryptoPlatform().safetyNumberOf(bobKey))
        assertNull(alice.safetyNumberOf("not base64 !!"))
    }

    @Test
    public fun usablePeerKey_requiresARealCurvePointNotOnlyBase64() = runTest {
        val mine = device()
        val peer = device().identityOrNull()!!.publicKey
        val invalidPoint = Bytes.encode(ByteArray(65).apply { this[0] = 0x04.toByte() })

        assertTrue(mine.isUsablePeerPublicKey(peer))
        assertTrue(mine.safetyNumberOf(invalidPoint) != null, "Base64 alone gives this invalid key a number")
        assertFalse(mine.isUsablePeerPublicKey(invalidPoint))
        assertFalse(mine.isUsablePeerPublicKey("not base64 !!"))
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

    /**
     * The sender has to be able to read the message it just sent back from the server row, where it
     * only exists as ciphertext sealed for the peer.
     */
    @Test
    public fun aDeviceOpensItsOwnSentMessage() = runTest {
        val alice = device()
        val bob = device()
        val sealed = alice.encryptSession(bob.identityOrNull()!!.publicKey, "my own words".encodeToByteArray())

        // The conversation is pinned to Bob's key; that pin must not block Alice's own copy.
        val opened = alice.decryptSession(
            sealed,
            expectedSenderKeys = listOf(bob.identityOrNull()!!.publicKey),
        )
        assertEquals("my own words", opened.decodeToString())
    }

    @Test
    public fun theSendersCopySurvivesARestoreOnAnotherDevice() = runTest {
        val alice = device()
        val bob = device()
        val sealed = alice.encryptSession(bob.identityOrNull()!!.publicKey, "still mine".encodeToByteArray())

        // A reinstall: the identity comes back from the backup, the conversation's pin does not.
        val restored = CryptoPlatform()
        restored.importKeyBundle(alice.exportKeyBundle())

        assertEquals("still mine", restored.decryptSession(sealed).decodeToString())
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
    public fun anEmptyPinRefusesPeerMessagesButStillOpensTheSendersOwnCopy() = runTest {
        val alice = device()
        val bob = device()
        val fromAlice = alice.encryptSession(bob.identityOrNull()!!.publicKey, "hello".encodeToByteArray())

        val refused = assertFailsWith<CryptoException> {
            bob.decryptSession(fromAlice, expectedSenderKeys = emptyList())
        }
        assertEquals(CryptoError.KeyUntrusted, refused.error)
        assertEquals(
            "hello",
            bob.decryptSession(fromAlice, expectedSenderKeys = listOf(alice.identityOrNull()!!.publicKey)).decodeToString(),
        )

        val fromBob = bob.encryptSession(alice.identityOrNull()!!.publicKey, "own copy".encodeToByteArray())
        assertEquals("own copy", bob.decryptSession(fromBob, expectedSenderKeys = emptyList()).decodeToString())
    }

    @Test
    public fun aCiphertextHeaderMustMatchTheLocallyExpectedSenderRole() = runTest {
        val mine = device()
        val peer = device()
        val myKey = mine.identityOrNull()!!.publicKey
        val peerKey = peer.identityOrNull()!!.publicKey
        val selfCopy = mine.encryptSession(peerKey, "from me".encodeToByteArray())
        val fromPeer = peer.encryptSession(myKey, "from peer".encodeToByteArray())

        assertEquals("from me", mine.decryptSession(selfCopy, listOf(peerKey), expectedSelfCopy = true).decodeToString())
        assertEquals("from peer", mine.decryptSession(fromPeer, listOf(peerKey), expectedSelfCopy = false).decodeToString())
        assertEquals(
            CryptoError.KeyUntrusted,
            assertFailsWith<CryptoException> {
                mine.decryptSession(selfCopy, listOf(peerKey), expectedSelfCopy = false)
            }.error,
        )
        assertEquals(
            CryptoError.KeyUntrusted,
            assertFailsWith<CryptoException> {
                mine.decryptSession(fromPeer, listOf(peerKey), expectedSelfCopy = true)
            }.error,
        )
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
    public fun linkedInstallationSharesAccountIdentityAndOpensExistingHistory() = runTest {
        val phone = device()
        val desktop = device()
        val desktopBeforeLink = desktop.identityOrNull()!!
        val phoneIdentity = phone.identityOrNull()!!

        // The phone seals the exported identity to the Desktop's freshly generated public key.
        val sealedBundle = phone.encryptSession(
            desktopBeforeLink.publicKey,
            phone.exportKeyBundle().encodeToByteArray(),
        )
        val openedBundle = desktop.decryptSession(sealedBundle).decodeToString()
        val linkedIdentity = desktop.importKeyBundleAsLinkedDevice(openedBundle)

        assertEquals(phoneIdentity.publicKey, linkedIdentity.publicKey)
        assertEquals(phoneIdentity.privateKey, linkedIdentity.privateKey)
        assertEquals(phoneIdentity.keyId, linkedIdentity.keyId)
        assertNotEquals(desktopBeforeLink.deviceId, linkedIdentity.deviceId)
        assertNotEquals(phoneIdentity.deviceId, linkedIdentity.deviceId)

        // Existing account history addressed to the phone key now opens on the linked Desktop.
        val friend = device()
        val history = friend.encryptSession(phoneIdentity.publicKey, "old encrypted history".encodeToByteArray())
        assertEquals(
            "old encrypted history",
            desktop.decryptSession(history, expectedSenderKeys = listOf(friend.identityOrNull()!!.publicKey))
                .decodeToString(),
        )

        // Either installation can send under the shared account identity and the peer can open it.
        val messageFromDesktop = desktop.encryptSession(friend.identityOrNull()!!.publicKey, "hello".encodeToByteArray())
        assertEquals("hello", friend.decryptSession(messageFromDesktop).decodeToString())
    }

    @Test
    public fun trustDefaultsToUnknownAndPersistsTheUsersExplicitMismatch() = runTest {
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
        assertEquals(TrustDecision.Untrusted, platform.trustDevice(fingerprint))
    }

    @Test
    public fun verificationIsScopedToThePeerAndPersistsOnlyForThatPeer() = runTest {
        val store = InMemoryCryptoKeyStore()
        val platform = CryptoPlatform(store)
        platform.ensureIdentity()
        val peer = device()
        val number = platform.safetyNumberOf(peer.identityOrNull()!!.publicKey)!!
        val alice = DeviceFingerprint(UserId("alice"), "", number)
        val someoneElse = alice.copy(userId = UserId("someone-else"))

        platform.setDeviceTrusted(alice, trusted = true)
        assertEquals(TrustDecision.Trusted, platform.trustDevice(alice))
        assertEquals(TrustDecision.Unknown, platform.trustDevice(someoneElse))
        assertEquals(TrustDecision.Unknown, platform.trustDevice(alice.copy(userId = UserId(""))))
        assertEquals(
            TrustDecision.Unknown,
            platform.trustDevice(DeviceFingerprint(UserId("stranger"), "", platform.identityOrNull()!!.keyId)),
        )

        val restarted = CryptoPlatform(store).also { it.ensureIdentity() }
        assertEquals(TrustDecision.Trusted, restarted.trustDevice(alice))
        assertEquals(TrustDecision.Unknown, restarted.trustDevice(someoneElse))
    }

    @Test
    public fun aFailedTrustWriteDoesNotShowVerifiedInMemory() = runTest {
        val delegate = InMemoryCryptoKeyStore()
        val failingStore = object : CryptoKeyStore by delegate {
            override suspend fun write(name: String, value: String) {
                if (name == "e2ee_trusted_devices") throw IllegalStateException("trust storage unavailable")
                delegate.write(name, value)
            }
        }
        val platform = CryptoPlatform(failingStore)
        platform.ensureIdentity()
        val fingerprint = DeviceFingerprint(UserId("peer"), "", "A".repeat(32))

        assertFailsWith<IllegalStateException> { platform.setDeviceTrusted(fingerprint, trusted = true) }
        assertEquals(TrustDecision.Unknown, platform.trustDevice(fingerprint))
    }

    @Test
    public fun aFailedMismatchWriteStillBlocksThisProcessFromSending() = runTest {
        val delegate = InMemoryCryptoKeyStore()
        var failRevocation = false
        val store = object : CryptoKeyStore by delegate {
            override suspend fun write(name: String, value: String) {
                if (failRevocation && name == "e2ee_trusted_devices") throw IllegalStateException("storage unavailable")
                delegate.write(name, value)
            }
        }
        val crypto = CryptoPlatform(store)
        crypto.ensureIdentity()
        val peer = device()
        val fingerprint = DeviceFingerprint(UserId("peer"), "", crypto.safetyNumberOf(peer.identityOrNull()!!.publicKey)!!)
        crypto.setDeviceTrusted(fingerprint, trusted = true)
        assertEquals(TrustDecision.Trusted, crypto.trustDevice(fingerprint))

        failRevocation = true
        assertFailsWith<IllegalStateException> { crypto.setDeviceTrusted(fingerprint, trusted = false) }
        assertEquals(TrustDecision.Untrusted, crypto.trustDevice(fingerprint))
        // After recovery the rejection is persisted; a restart cannot downgrade it to TOFU.
        failRevocation = false
        crypto.setDeviceTrusted(fingerprint, trusted = false)
        assertEquals(TrustDecision.Untrusted, crypto.trustDevice(fingerprint))
        assertEquals(TrustDecision.Untrusted, CryptoPlatform(delegate).also { it.ensureIdentity() }.trustDevice(fingerprint))
    }

    @Test
    public fun anUnverifiedFirstKeyCanBeRejectedWithoutRejectingAnotherAccount() = runTest {
        val store = InMemoryCryptoKeyStore()
        val crypto = CryptoPlatform(store).also { it.ensureIdentity() }
        val peer = device()
        val number = crypto.safetyNumberOf(peer.identityOrNull()!!.publicKey)!!
        val rejected = DeviceFingerprint(UserId("alice"), "", number)
        val anotherAccount = rejected.copy(userId = UserId("bob"))

        assertEquals(TrustDecision.Unknown, crypto.trustDevice(rejected))
        crypto.setDeviceTrusted(rejected, trusted = false)
        val restarted = CryptoPlatform(store).also { it.ensureIdentity() }
        assertEquals(TrustDecision.Untrusted, restarted.trustDevice(rejected))
        assertEquals(TrustDecision.Unknown, restarted.trustDevice(anotherAccount))
        restarted.setDeviceTrusted(rejected, trusted = true)
        assertEquals(TrustDecision.Trusted, CryptoPlatform(store).also { it.ensureIdentity() }.trustDevice(rejected))
    }

    @Test
    public fun importingAnIdentityLoadsItsPersistedMismatchBeforeAnySend() = runTest {
        val store = InMemoryCryptoKeyStore()
        val original = CryptoPlatform(store).also { it.ensureIdentity() }
        val peer = device()
        val fingerprint = DeviceFingerprint(
            UserId("peer"), "", original.safetyNumberOf(peer.identityOrNull()!!.publicKey)!!,
        )
        original.setDeviceTrusted(fingerprint, trusted = false)
        val bundle = original.exportKeyBundle()

        // Import on a fresh platform does not call ensureIdentity first. The trust state must
        // still be read, otherwise the rejected key would look like a new first-contact key.
        val imported = CryptoPlatform(store)
        imported.importKeyBundle(bundle)
        assertEquals(TrustDecision.Untrusted, imported.trustDevice(fingerprint))
    }

    @Test
    public fun malformedTrustRecordsMustNotBecomeFirstUsePermission() = runTest {
        val store = InMemoryCryptoKeyStore()
        val crypto = CryptoPlatform(store).also { it.ensureIdentity() }
        val number = crypto.safetyNumberOf(device().identityOrNull()!!.publicKey)!!
        store.write("e2ee_trusted_devices", "damaged trust records")

        val restarted = CryptoPlatform(store).also { it.ensureIdentity() }
        val fingerprint = DeviceFingerprint(UserId("peer"), "", number)
        assertEquals(TrustDecision.Untrusted, restarted.trustDevice(fingerprint))
        restarted.setDeviceTrusted(fingerprint, trusted = true)
        assertEquals(TrustDecision.Trusted, restarted.trustDevice(fingerprint))
    }

    @Test
    public fun oldUnscopedVerificationCannotBeMistakenForAComparedPeer() = runTest {
        val store = InMemoryCryptoKeyStore()
        val platform = CryptoPlatform(store)
        platform.ensureIdentity()
        val peer = device()
        val number = platform.safetyNumberOf(peer.identityOrNull()!!.publicKey)!!
        // Previous versions wrote bare safety numbers; there is no peer id to restore from them.
        store.write("e2ee_trusted_devices", "[\"$number\"]")
        val restarted = CryptoPlatform(store).also { it.ensureIdentity() }
        val fingerprint = DeviceFingerprint(UserId("alice"), "", number)

        assertEquals(TrustDecision.Unknown, restarted.trustDevice(fingerprint))
        restarted.setDeviceTrusted(fingerprint, trusted = true)
        assertEquals(TrustDecision.Trusted, restarted.trustDevice(fingerprint))
    }

    /**
     * The same wire format, produced by an implementation that shares no code with this module:
     * `tools/e2ee-vectors/reference.py` (Python `cryptography`) sealed this ciphertext for the
     * private key below. If this test passes, the format is not merely self-consistent — a second
     * implementation derives the same HKDF key from the same bytes, reads the same header as
     * associated data and agrees on the fingerprint. Regenerate the vectors with that script.
     */
    @Test
    public fun opensACiphertextFromAnIndependentImplementation() = runTest {
        val device = CryptoPlatform()
        device.importKeyBundle(
            """{"version":1,"deviceId":"00000000-0000-4000-8000-000000000000",""" +
                """"publicKey":"$VECTOR_RECEIVER_PUBLIC_KEY",""" +
                """"privateKey":"$VECTOR_RECEIVER_PRIVATE_KEY",""" +
                """"createdAt":"2026-10-26T00:00:00Z"}""",
        )

        val opened = device.decryptSession(
            EncryptedMessage(
                ciphertext = VECTOR_CIPHERTEXT,
                nonce = VECTOR_NONCE,
                senderKeyId = VECTOR_SENDER_KEY_ID,
            ),
            expectedSenderKeys = listOf(VECTOR_SENDER_PUBLIC_KEY),
        )
        assertEquals(VECTOR_PLAINTEXT, opened.decodeToString())

        // The same row is refused when the conversation is pinned to another key.
        val wrongPin = assertFailsWith<CryptoException> {
            device.decryptSession(
                EncryptedMessage(
                    ciphertext = VECTOR_CIPHERTEXT,
                    nonce = VECTOR_NONCE,
                    senderKeyId = VECTOR_SENDER_KEY_ID,
                ),
                expectedSenderKeys = listOf(VECTOR_RECEIVER_PUBLIC_KEY),
            )
        }
        assertEquals(CryptoError.KeyUntrusted, wrongPin.error)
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

    @Test
    public fun fileChunksRoundTripAndTheSizeMatchesWhatIsUploaded() {
        val platform = CryptoPlatform()
        // The production key generator enforces a 64 KiB minimum; three chunks exercise the
        // boundaries without relaxing that limit merely to make this test small.
        val chunkSize = 64 * 1024
        val fileKey = platform.newFileKey(chunkSizeBytes = chunkSize)
        val plaintext = ByteArray(chunkSize * 2 + 452) { index -> (index % 251).toByte() }

        val chunks = plaintext.asList()
            .chunked(fileKey.chunkSizeBytes)
            .mapIndexed { index, bytes -> index to platform.sealFileChunk(fileKey, index, bytes.toByteArray()) }

        // The size the upload declares is the size the receiver can walk: no extra framing.
        assertEquals(plaintext.size + 3L * 16L, platform.sealedFileSize(plaintext.size.toLong(), fileKey))
        assertEquals(3, platform.fileChunkCount(plaintext.size.toLong(), fileKey))
        assertEquals(platform.sealedFileSize(plaintext.size.toLong(), fileKey), chunks.sumOf { it.second.size.toLong() })

        val opened = chunks
            .sortedBy { it.first }
            .flatMap { (index, ciphertext) -> platform.openFileChunk(fileKey, index, ciphertext).asList() }
            .toByteArray()
        assertContentEquals(plaintext, opened)
    }

    @Test
    public fun aReorderedOrTamperedFileChunkDoesNotOpen() {
        val platform = CryptoPlatform()
        val chunkSize = 64 * 1024
        val fileKey = platform.newFileKey(chunkSizeBytes = chunkSize)
        val first = platform.sealFileChunk(fileKey, 0, ByteArray(chunkSize) { 1 })
        val second = platform.sealFileChunk(fileKey, 1, ByteArray(chunkSize) { 2 })

        // Swapping two chunks fails: the index is bound in both nonce and associated data.
        assertEquals(
            CryptoError.DecryptionFailed,
            assertFailsWith<CryptoException> { platform.openFileChunk(fileKey, 0, second) }.error,
        )

        val damaged = second.copyOf()
        damaged[0] = (damaged[0].toInt() xor 0xFF).toByte()
        assertEquals(
            CryptoError.DecryptionFailed,
            assertFailsWith<CryptoException> { platform.openFileChunk(fileKey, 1, damaged) }.error,
        )

        // A chunk of another file does not open either: the key is per file.
        val otherKey = platform.newFileKey(chunkSizeBytes = chunkSize)
        assertEquals(
            CryptoError.DecryptionFailed,
            assertFailsWith<CryptoException> { platform.openFileChunk(otherKey, 0, first) }.error,
        )
    }

    @Test
    public fun fileKeyGeneratorRejectsTinyChunks() {
        val platform = CryptoPlatform()
        assertFailsWith<IllegalArgumentException> { platform.newFileKey(chunkSizeBytes = 1024) }
        assertFailsWith<IllegalArgumentException> { platform.newFileKey(chunkSizeBytes = 0) }
    }

    private companion object {
        // --- Known-answer vectors from tools/e2ee-vectors/reference.py --------------------------
        // The scalar is a fixed test value; no device ever uses it.
        const val VECTOR_RECEIVER_PRIVATE_KEY =
            "ERERERERERERERERERERERERERERERERERERERERERE"
        const val VECTOR_RECEIVER_PUBLIC_KEY =
            "BAIX5hfwtkQ5KCePlpmeaaI6TywVK99tbN9m5bgCgtTtGUp968uXcS0t2jyoWqh2Wlb0X8dYWZZS8ol8ZTBuV5Q"
        const val VECTOR_SENDER_PUBLIC_KEY =
            "BNZak5d8qj0bCBhS_1ennkZfFmBXcwS66tUF3TpIWJzzUBheiVNy32Ih6joTdVfkc_3bZ1XwW9UHw8Uz_OnJEoU"
        const val VECTOR_PLAINTEXT = "MetoChat E2EE cross-implementation vector"
        const val VECTOR_CIPHERTEXT =
            "AEEEUadYCDOJjqGxg8vXNQpAmQeMbvHB4Y6XDNdoMDXyXn0BEFInErC1p8_wgWhUhphKlOaDHtrEbnNg-p2D" +
                "SnqBoQBBBNZak5d8qj0bCBhS_1ennkZfFmBXcwS66tUF3TpIWJzzUBheiVNy32Ih6joTdVfkc_3bZ1XwW9UHw8U" +
                "z_OnJEoUAOfdWUN1KFV5DboQuMO0fAITAF1cgYMNdda9xnhusCNRHZ-aOqVy5cmD_lAd_bCN_b21DmYSopUBu7TFVd" +
                "Eio2ZzTVU5antEDrrOEFJuIGq6Z-uYQqgACj_aCTA2JIDzhkpQqMF3aova1adJoYD8ofXov4g"
        const val VECTOR_NONCE = "AAECAwQFBgcICQoL"
        const val VECTOR_SENDER_KEY_ID = "6FC66A90486171CA69B512BE185D66A7"
    }
}
