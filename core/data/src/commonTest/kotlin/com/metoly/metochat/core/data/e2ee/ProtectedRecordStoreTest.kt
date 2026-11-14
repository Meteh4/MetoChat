@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.CryptoPlatform
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * Records sealed and opened through the vault boundary (P01-007): the master key stays in the vault, the per-record key is derived, and
 * every way of failing is closed — absent, locked, tampered, another label, another master key.
 */
class ProtectedRecordStoreTest {

    private val crypto = CryptoPlatform()
    private val context = ProtectedRecordContext(
        ownerId = "owner-1",
        label = "identity-key",
        recordKey = "crypto:identity",
        schemaGeneration = 7,
    )
    private val plaintext = "the private half of an identity".encodeToByteArray()

    @Test
    fun aRecordWrittenThroughTheVaultOpensAgain() = runTest {
        val vault = FakeMasterKeyVault()
        val store = ProtectedRecordStore(vault, crypto)

        val sealed = assertIs<ProtectedRecordSeal.Stored>(store.write(context, plaintext))
        val opened = store.open(context, sealed.bytes)

        assertEquals(plaintext.toList(), assertIs<ProtectedRecordUnseal.Plaintext>(opened).bytes.toList())
        assertTrue(
            plaintext.toList().let { p -> sealed.bytes.toList().windowed(p.size).none { it == p } },
            "the stored bytes contain the plaintext",
        )
    }

    @Test
    fun withoutAMasterKeyNothingIsWrittenAndNoneIsInvented() = runTest {
        val vault = FakeMasterKeyVault(masterKey = null)
        val store = ProtectedRecordStore(vault, crypto)

        val sealed = store.write(context, plaintext)

        assertEquals(ProtectedRecordSeal.NoMasterKey, sealed)
        assertEquals(0, vault.writes, "a master key was generated silently, which would orphan every record sealed under the old one")
    }

    @Test
    fun aLockedVaultRefusesBothDirectionsWithoutFallingBack() = runTest {
        val vault = FakeMasterKeyVault()
        val store = ProtectedRecordStore(vault, crypto)
        val sealed = assertIs<ProtectedRecordSeal.Stored>(store.write(context, plaintext))

        vault.state = VaultState.Locked

        assertEquals(ProtectedRecordSeal.Refused(VaultState.Locked), store.write(context, plaintext))
        assertEquals(ProtectedRecordUnseal.Refused(VaultState.Locked), store.open(context, sealed.bytes))
    }

    @Test
    fun aTamperedRecordDoesNotOpen() = runTest {
        val store = ProtectedRecordStore(FakeMasterKeyVault(), crypto)
        val sealed = assertIs<ProtectedRecordSeal.Stored>(store.write(context, plaintext))
        val tampered = sealed.bytes.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }

        assertEquals(ProtectedRecordUnseal.NotAuthenticated, store.open(context, tampered))
    }

    @Test
    fun aRecordWrittenUnderAnotherLabelDoesNotOpen() = runTest {
        val store = ProtectedRecordStore(FakeMasterKeyVault(), crypto)
        val sealed = assertIs<ProtectedRecordSeal.Stored>(store.write(context, plaintext))

        val opened = store.open(context.copy(label = "draft-text"), sealed.bytes)

        assertEquals(ProtectedRecordUnseal.NotAuthenticated, opened)
    }

    @Test
    fun aRecordWrittenUnderAnotherMasterKeyDoesNotOpen() = runTest {
        val sealed = assertIs<ProtectedRecordSeal.Stored>(
            ProtectedRecordStore(FakeMasterKeyVault(ByteArray(32) { 7 }), crypto).write(context, plaintext),
        )
        val otherDevice = ProtectedRecordStore(FakeMasterKeyVault(ByteArray(32) { 9 }), crypto)

        assertEquals(ProtectedRecordUnseal.NotAuthenticated, otherDevice.open(context, sealed.bytes))
    }

    @Test
    fun bytesTooShortToBeARecordAreRefusedBeforeAnyKeyIsDerived() = runTest {
        val vault = FakeMasterKeyVault()
        val store = ProtectedRecordStore(vault, crypto)

        assertEquals(ProtectedRecordUnseal.Unreadable, store.open(context, byteArrayOf(1, 2, 3)))
        assertEquals(0, vault.reads, "a key was read for bytes that cannot be a record")
    }
}

/**
 * A vault whose answer the test sets. Every `read` is counted, because one of the cases is that the vault is not even asked when the bytes
 * cannot be a record.
 */
private class FakeMasterKeyVault(
    private val masterKey: ByteArray? = ByteArray(32) { 7 },
) : ProtectedSecretVault {

    var state: VaultState? = null
    var writes: Int = 0
        private set
    var reads: Int = 0
        private set

    override suspend fun read(name: String): ProtectedSecretRead {
        reads++
        state?.let { return ProtectedSecretRead.Failed(it) }
        if (name != RECORD_MASTER_KEY_NAME) return ProtectedSecretRead.Absent
        val key = masterKey ?: return ProtectedSecretRead.Absent
        return ProtectedSecretRead.Available(SecretMaterial(key))
    }

    override suspend fun write(name: String, material: SecretMaterial): ProtectedSecretWrite {
        writes++
        state?.let { return ProtectedSecretWrite.Refused(it) }
        return ProtectedSecretWrite.Stored
    }

    override suspend fun delete(name: String) = Unit
}
