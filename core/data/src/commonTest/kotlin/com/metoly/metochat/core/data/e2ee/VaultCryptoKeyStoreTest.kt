@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.InMemoryCryptoKeyStore
import com.metoly.metochat.core.crypto.KeyStoreRead
import com.metoly.metochat.core.crypto.KeyStoreUnreadable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * P01-012's storage half: a sealed name goes through the vault, and a refusal has nowhere else to go.
 *
 * The plain store is the legacy `MetadataCryptoKeyStore` in miniature: if any value reaches it, the migration has a hole.
 */
class VaultCryptoKeyStoreTest {

    private val vault = FakeVault()
    private val plain = InMemoryCryptoKeyStore()
    private val store = VaultCryptoKeyStore(vault, setOf(SEALED), plain)

    @Test
    fun aSealedNameNeverReachesThePlainStore() = runTest {
        store.writeState(SEALED, VALUE)

        assertEquals(VALUE, assertIs<KeyStoreRead.Value>(store.readState(SEALED)).value)
        assertNull(plain.read(SEALED), "the legacy store must not hold the value the vault sealed")
        val stored = requireNotNull(vault.stored(SEALED))
        assertFalse(
            stored.decodeToString().contains(VALUE),
            "the vault must not hold it in the clear: ${stored.decodeToString()}",
        )
    }

    @Test
    fun aNameOutsideTheMigrationIsStillPlain() = runTest {
        store.writeState(OTHER, VALUE)

        assertEquals(VALUE, plain.read(OTHER))
        assertNull(vault.stored(OTHER))
    }

    @Test
    fun aLockedVaultRefusesInsteadOfReportingAbsence() = runTest {
        store.writeState(SEALED, VALUE)
        vault.locked = true

        assertEquals(KeyStoreRead.Unreadable(KeyStoreUnreadable.Locked), store.readState(SEALED))
        assertNull(store.read(SEALED), "the old interface still answers null, which is why the state one exists")
        assertNull(plain.read(SEALED), "a locked vault must not fall back to the plaintext store")
    }

    @Test
    fun aRefusedWriteThrowsRatherThanPretending() = runTest {
        vault.locked = true
        var refused = false

        try {
            store.writeState(SEALED, VALUE)
        } catch (error: IllegalStateException) {
            refused = true
        }

        assertTrue(refused, "a refused write must throw rather than leave the caller believing it was saved")
        assertNull(plain.read(SEALED))
    }

    @Test
    fun anUnwrittenNameIsAbsentRatherThanUnreadable() = runTest {
        assertEquals(KeyStoreRead.Absent, store.readState(SEALED))
    }

    @Test
    fun deletingTouchesOnlyTheSideTheNameBelongsTo() = runTest {
        store.writeState(SEALED, VALUE)
        store.writeState(OTHER, VALUE)

        store.delete(SEALED)

        assertEquals(KeyStoreRead.Absent, store.readState(SEALED))
        assertEquals(VALUE, plain.read(OTHER))
    }

    private class FakeVault : ProtectedSecretVault {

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
            // A provider transforms, and a transforming fake has to undo it on the way back — otherwise no round trip is being tested.
            sealed[name] = transform(material.bytes())
            return ProtectedSecretWrite.Stored
        }

        override suspend fun delete(name: String) {
            sealed.remove(name)
        }

        private fun transform(bytes: ByteArray): ByteArray = ByteArray(bytes.size) { (bytes[it].toInt() xor 0x5A).toByte() }
    }

    private companion object {
        const val SEALED = "e2ee_identity"
        const val OTHER = "e2ee_trusted_devices"
        const val VALUE = "{\"identity\":\"sealed-value\"}"
    }
}
