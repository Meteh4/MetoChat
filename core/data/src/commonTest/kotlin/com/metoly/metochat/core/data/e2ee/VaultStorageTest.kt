@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.fake.FakeMetadataDao
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * P01-019's durable half: the `metadata` table as a store of sealed bytes, and the migration marker that has to survive a process death.
 *
 * The claims worth testing are the boring ones — arbitrary bytes go in and come out, a row that does not decode is absent rather than bytes, a sealed record and a
 * legacy plaintext secret can share a name, and a marker written by one process is read by the next.
 */
class VaultStorageTest {

    private val metadata = FakeMetadataDao()
    private val store = MetadataSecretCiphertextStore(metadata)
    private val journal = MetadataMigrationJournal(metadata)

    /** Sealed bytes are not text: high bytes and zeros have to survive a TEXT column. */
    private val sealed = ByteArray(256) { (it xor 0x80).toByte() }

    @Test
    fun arbitraryBytesSurviveTheTextColumn() = runTest {
        store.write(NAME, sealed)

        assertEquals(sealed.toList(), store.read(NAME)?.toList())
    }

    @Test
    fun theRowIsNotThePlaintextUnderAnotherName() = runTest {
        val plaintext = "identity-key-material".encodeToByteArray()

        store.write(NAME, plaintext)

        val row = metadata.rows.value.getValue(MetadataSecretCiphertextStore.NAME_PREFIX + NAME)
        assertNotEquals(plaintext.decodeToString(), row, "the store must not hand the plaintext to the column as text")
        assertTrue(row.isNotEmpty())
    }

    @Test
    fun deletingRemovesTheRowAndReadsAsAbsent() = runTest {
        store.write(NAME, sealed)
        store.delete(NAME)

        assertNull(store.read(NAME))
        assertNull(metadata.rows.value[MetadataSecretCiphertextStore.NAME_PREFIX + NAME])
    }

    @Test
    fun aRowThatDoesNotDecodeReadsAsAbsentRatherThanAsBytes() = runTest {
        metadata.rows.value = mapOf(MetadataSecretCiphertextStore.NAME_PREFIX + NAME to "not base64 !!")

        assertNull(store.read(NAME), "a corrupt row must not become bytes the vault would then try to authenticate")
    }

    @Test
    fun aSealedRecordAndALegacySecretCanShareAName() = runTest {
        val legacy = "crypto-$NAME"

        store.write(NAME, sealed)
        metadata.rows.value = metadata.rows.value + (legacy to "plaintext-identity")

        assertEquals(sealed.toList(), store.read(NAME)?.toList())
        assertEquals("plaintext-identity", metadata.rows.value.getValue(legacy), "the migration needs both to exist at once")
    }

    @Test
    fun aMarkedClassSurvivesANewProcess() = runTest {
        journal.mark(NAME, MigrationMarker.Complete)

        // A new process reads the table, not a field in memory.
        val nextRun = MetadataMigrationJournal(metadata)

        assertEquals(MigrationMarker.Complete, nextRun.marker(NAME))
    }

    @Test
    fun pendingAndCompleteAreNotTheSameAnswer() = runTest {
        journal.mark(NAME, MigrationMarker.Pending)
        assertEquals(MigrationMarker.Pending, journal.marker(NAME))

        journal.mark(NAME, MigrationMarker.Complete)
        assertEquals(MigrationMarker.Complete, journal.marker(NAME))
    }

    @Test
    fun anUnattemptedClassIsNotPending() = runTest {
        assertNull(journal.marker(NAME), "\"never attempted\" must not be confused with \"half done\"")
    }

    @Test
    fun aHandEditedMarkerClaimsNothing() = runTest {
        metadata.rows.value = mapOf(MetadataMigrationJournal.NAME_PREFIX + NAME to "yes")

        assertNull(journal.marker(NAME))
    }

    @Test
    fun theMigrationReadsWhatTheJournalWrites() = runTest {
        val vault = WrappingKeyVault(CountingWrappingKey(), store)
        val legacy = FakeLegacy(mapOf(NAME to "legacy-secret".encodeToByteArray()))

        val outcome = SecretClassMigration(vault, legacy, journal).migrate(NAME)

        assertEquals(MigrationOutcome.Migrated(NAME), outcome)
        assertEquals(MigrationMarker.Complete, MetadataMigrationJournal(metadata).marker(NAME))
        assertNull(legacy.records[NAME], "the plaintext row is gone")
        assertTrue(vault.read(NAME) is ProtectedSecretRead.Available, "and the sealed one can still be opened")
    }

    private class FakeLegacy(var records: Map<String, ByteArray>) : LegacySecretSource {

        override suspend fun read(name: String): ByteArray? = records[name]?.copyOf()

        override suspend fun delete(name: String) {
            records = records - name
        }
    }

    /** A wrapping key that transforms instead of pretending: the sealed bytes must not be the plaintext. */
    private class CountingWrappingKey : WrappingKeyProvider {

        override fun usability(): VaultState? = null

        override fun wrap(plaintext: ByteArray): WrappingResult = WrappingResult.Bytes(transform(plaintext))

        override fun unwrap(wrapped: ByteArray): WrappingResult = WrappingResult.Bytes(transform(wrapped))

        private fun transform(bytes: ByteArray): ByteArray = ByteArray(bytes.size) { (bytes[it].toInt() xor 0x5A).toByte() }
    }

    private companion object {
        const val NAME = "identity:e2ee_identity"
    }
}
