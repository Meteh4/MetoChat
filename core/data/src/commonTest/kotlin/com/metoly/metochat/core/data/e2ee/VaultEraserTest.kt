@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.InMemoryCryptoKeyStore
import com.metoly.metochat.core.data.fake.FakeMetadataDao
import com.metoly.metochat.core.database.entity.MetadataEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * P01-030 / ADR 0082: an account's protected secrets are erased by name and verified by read-back.
 *
 * The cases are chosen around the two ways this can lie: deleting a name and reporting success without reading it back, and treating a delete that did nothing as a
 * delete that worked.
 */
class VaultEraserTest {

    @Test
    fun everyManifestNameIsDeletedAndVerifiedAbsent() = runTest {
        val store = RecordTestVault.store()
        val vault = WrappingKeyVault(VaultForTest(store), store)
        val metadata = FakeMetadataDao()
        for (name in listOf("record-master-key", "group-sender-key:g1:u1")) {
            vault.write(name, SecretMaterial(ByteArray(32) { 7 }))
        }
        metadata.rows.value = mapOf(
            ManifestVaultEraser.manifestKey(OWNER) to "record-master-key\ngroup-sender-key:g1:u1",
        )

        val outcome = ManifestVaultEraser(vault, metadata).erase(OWNER)

        assertEquals(VaultEraseOutcome.Complete, outcome)
        for (name in listOf("record-master-key", "group-sender-key:g1:u1")) {
            assertIs<ProtectedSecretRead.Absent>(vault.read(name), "$name still reads back after the erase")
        }
        assertNull(metadata.rows.value[ManifestVaultEraser.manifestKey(OWNER)], "the manifest outlived the erase")
    }

    @Test
    fun aDeleteThatDoesNothingIsReportedAsIncomplete() = runTest {
        // The vault accepts the delete and keeps the secret: the failure this class exists to catch.
        val vault = object : ProtectedSecretVault {
            private val stored = mutableMapOf("record-master-key" to SecretMaterial(ByteArray(32)))

            override suspend fun read(name: String): ProtectedSecretRead =
                stored[name]?.let { ProtectedSecretRead.Available(it) } ?: ProtectedSecretRead.Absent

            override suspend fun write(name: String, material: SecretMaterial): ProtectedSecretWrite =
                ProtectedSecretWrite.Stored

            override suspend fun delete(name: String) = Unit
        }
        val metadata = FakeMetadataDao()
        metadata.rows.value = mapOf(ManifestVaultEraser.manifestKey(OWNER) to "record-master-key")

        val outcome = ManifestVaultEraser(vault, metadata).erase(OWNER)

        assertIs<VaultEraseOutcome.Incomplete>(outcome)
        assertEquals(setOf("record-master-key"), outcome.remaining.toSet())
    }

    @Test
    fun anInstallationWithoutAManifestStillDeletesTheFixedNames() = runTest {
        val store = RecordTestVault.store()
        val vault = WrappingKeyVault(VaultForTest(store), store)
        vault.write(RECORD_MASTER_KEY_NAME, SecretMaterial(ByteArray(32) { 3 }))

        val outcome = ManifestVaultEraser(vault, FakeMetadataDao()).erase(OWNER)

        assertEquals(VaultEraseOutcome.Complete, outcome)
        assertIs<ProtectedSecretRead.Absent>(vault.read(RECORD_MASTER_KEY_NAME))
    }

    @Test
    fun aNameIsRecordedBeforeTheSecretExists() = runTest {
        val metadata = FakeMetadataDao()

        recordVaultName(metadata, OWNER, "group-sender-key:g1:u1")
        recordVaultName(metadata, OWNER, "group-sender-key:g1:u1")

        val names = metadata.rows.value[ManifestVaultEraser.manifestKey(OWNER)]?.lines()?.filter { it.isNotBlank() }
        assertEquals(listOf("group-sender-key:g1:u1"), names, "the manifest recorded the name twice or not at all")
    }

    @Test
    fun aSealedNameIsRecordedByTheStoreThatWritesItAndIsThenErasable() = runTest {
        // The production path, not a hand-built manifest: the name reaches the manifest because it passed through the one place every sealed write passes through,
        // and the erase that follows can therefore find it, delete it and prove it gone.
        val ciphertext = RecordTestVault.store()
        val vault = WrappingKeyVault(VaultForTest(ciphertext), ciphertext)
        val metadata = FakeMetadataDao()
        val store = VaultCryptoKeyStore(
            vault = vault,
            sealedNames = setOf(GROUP_KEY),
            plain = InMemoryCryptoKeyStore(),
            journal = Journal(),
            recorded = VaultNameRecorder { name -> recordVaultName(metadata, OWNER, name) },
        )

        store.writeState(GROUP_KEY, "a group sender key")

        assertEquals(
            listOf(GROUP_KEY),
            metadata.rows.value[ManifestVaultEraser.manifestKey(OWNER)]?.lines()?.filter { it.isNotBlank() },
            "the write did not record the name it will need to erase",
        )

        assertEquals(VaultEraseOutcome.Complete, ManifestVaultEraser(vault, metadata).erase(OWNER))
        assertIs<ProtectedSecretRead.Absent>(vault.read(GROUP_KEY), "the group secret outlived its account")
    }

    private class Journal : MigrationJournal {

        private val markers = mutableMapOf<String, MigrationMarker>()

        override suspend fun marker(name: String): MigrationMarker? = markers[name]

        override suspend fun mark(name: String, marker: MigrationMarker) {
            markers[name] = marker
        }
    }

    private companion object {
        const val OWNER = "user-1"
        const val GROUP_KEY = "group-sender-key:g1:u1"
    }
}
