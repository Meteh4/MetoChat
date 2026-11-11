@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.InMemoryCryptoKeyStore
import com.metoly.metochat.core.domain.group.GroupSenderKeyMaterial
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * P01-014: group sender keys and member pins live in the vault, and a screen lock is not a reason to mint a new epoch or accept a new pin.
 *
 * The two failures this class exists to make impossible are the ones a plain `CryptoKeyStore.read` invites: a locked vault answers `null`, and both consumers used to
 * read `null` as "first time" — one minting an epoch nobody asked for, the other pinning a key it had never seen.
 */
class GroupSecretVaultBindingTest {

    private val vault = VaultFake()
    private val plain = InMemoryCryptoKeyStore()
    private val store = VaultCryptoKeyStore(
        vault = vault,
        sealedNames = emptySet(),
        plain = plain,
        journal = Journal(),
        sealedPrefixes = GROUP_SECRET_PREFIXES,
    )
    private val sessions = PersistentGroupKeySessionStore(store)
    private val pins = PersistentGroupMemberKeyPins(store)

    @Test
    fun aSenderKeyIsSealedAndStillOpens() = runTest {
        sessions.write(GROUP, 1, SENDER, IDENTITY, material(seed = 1))

        val read = assertNotNull(sessions.read(GROUP, 1, SENDER, IDENTITY))
        assertEquals(32, read.encryptionKey.size)
        assertNull(plain.read("group-sender-key:v1:$GROUP:$SENDER:$IDENTITY"), "a sealed key must not be in the legacy store")
        assertNotNull(vault.stored("group-sender-key:v1:$GROUP:$SENDER:$IDENTITY"), "the key must be in the vault")
    }

    @Test
    fun aPlaintextSenderKeyMovesOnItsFirstRead() = runTest {
        // The state a device upgraded from: the same record written through the plain store by the previous version.
        val legacyStore = InMemoryCryptoKeyStore()
        PersistentGroupKeySessionStore(legacyStore).write(GROUP, 1, SENDER, IDENTITY, material(seed = 2))
        val migrating = PersistentGroupKeySessionStore(
            VaultCryptoKeyStore(
                vault = vault,
                sealedNames = emptySet(),
                plain = legacyStore,
                journal = Journal(),
                sealedPrefixes = GROUP_SECRET_PREFIXES,
            ),
        )

        val read = assertNotNull(migrating.read(GROUP, 1, SENDER, IDENTITY))

        assertEquals(2, read.encryptionKey.first().toInt())
        assertNull(legacyStore.read("group-sender-key:v1:$GROUP:$SENDER:$IDENTITY"), "the legacy row is moved, not copied")
    }

    @Test
    fun aLockedVaultDoesNotWriteOverTheEpochItCannotSee() = runTest {
        sessions.write(GROUP, 1, SENDER, IDENTITY, material(seed = 3))
        vault.locked = true

        sessions.write(GROUP, 2, SENDER, IDENTITY, material(seed = 4))
        vault.locked = false

        assertNotNull(sessions.read(GROUP, 1, SENDER, IDENTITY), "the epoch that could decrypt is still there")
        assertNull(sessions.read(GROUP, 2, SENDER, IDENTITY), "no epoch was minted on a lock screen")
    }

    @Test
    fun aLockedVaultDoesNotPinAMemberKey() = runTest {
        assertTrue(pins.pinFirstSeen(GROUP, MEMBER, "a2V5LWE"), "the first pin is taken while the vault is open")
        vault.locked = true

        val pinned = pins.pinFirstSeen(GROUP, MEMBER, "a2V5LWI")
        vault.locked = false

        assertTrue(!pinned, "a key the device cannot compare against must not be pinned")
        assertEquals("a2V5LWE", pins.pinnedKey(GROUP, MEMBER))
    }

    @Test
    fun aMemberPinIsNotReplacedWhileLocked() = runTest {
        pins.pinFirstSeen(GROUP, MEMBER, "a2V5LWE")
        vault.locked = true

        pins.replace(GROUP, MEMBER, "a2V5LWI")
        vault.locked = false

        assertEquals("a2V5LWE", pins.pinnedKey(GROUP, MEMBER), "a locked vault must not accept a replacement it cannot store")
    }

    @Test
    fun aNameOutsideTheClassStaysPlain() = runTest {
        store.writeState("something-else", "value")

        assertEquals("value", plain.read("something-else"))
        assertNull(vault.stored("something-else"))
    }

    private fun material(seed: Byte, privateKey: String? = null) = GroupSenderKeyMaterial(
        encryptionKey = ByteArray(32) { seed },
        signingPublicKey = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(ByteArray(32) { seed }),
        signingPrivateKey = privateKey,
    )

    private class Journal : MigrationJournal {

        private val markers = mutableMapOf<String, MigrationMarker>()

        override suspend fun marker(name: String): MigrationMarker? = markers[name]

        override suspend fun mark(name: String, marker: MigrationMarker) {
            markers[name] = marker
        }
    }

    private class VaultFake : ProtectedSecretVault {

        var locked = false
        private val sealed = mutableMapOf<String, ByteArray>()

        fun stored(name: String): ByteArray? = sealed[name]

        override suspend fun read(name: String): ProtectedSecretRead {
            if (locked) return ProtectedSecretRead.Failed(VaultState.Locked)
            val bytes = sealed[name] ?: return ProtectedSecretRead.Absent
            return ProtectedSecretRead.Available(SecretMaterial(transform(bytes)))
        }

        override suspend fun write(name: String, material: SecretMaterial): ProtectedSecretWrite {
            if (locked) return ProtectedSecretWrite.Refused(VaultState.Locked)
            sealed[name] = transform(material.bytes())
            return ProtectedSecretWrite.Stored
        }

        override suspend fun delete(name: String) {
            sealed.remove(name)
        }

        private fun transform(bytes: ByteArray): ByteArray = ByteArray(bytes.size) { (bytes[it].toInt() xor 0x5A).toByte() }
    }

    private companion object {
        const val GROUP = "group-1"
        const val SENDER = "alice"
        const val MEMBER = "bob"
        const val IDENTITY = "identity-a"
    }
}
