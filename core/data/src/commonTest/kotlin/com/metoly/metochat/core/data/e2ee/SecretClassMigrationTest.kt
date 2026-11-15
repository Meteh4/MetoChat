@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * P01-011 and P01-024: one legacy class moves into the vault, and every way that can be interrupted is a state the next run finishes.
 *
 * The fakes stand in for the two stores the migration talks to, and [StopAfter] stands in for the one thing a host test cannot do — kill the process
 * between two writes. Nothing here asserts that the real Keystore works; that is P01-003's device check.
 */
class SecretClassMigrationTest {

    private val vault = FakeVault()
    private val legacy = FakeLegacy()
    private val journal = FakeJournal()

    /** A legacy record that looks like the `crypto:e2ee_identity` row this migration is built for. */
    private val plaintext = "{\"identityKey\":\"legacy-secret\"}".encodeToByteArray()

    @Test
    fun aFirstRunSealsTheSecretAndDeletesTheLegacyRecord() = runTest {
        legacy.records[NAME] = plaintext

        val outcome = migration().migrate(NAME)

        assertEquals(MigrationOutcome.Migrated(NAME), outcome)
        assertEquals(plaintext.toList(), vault.stored.getValue(NAME).toList())
        assertNull(legacy.records[NAME], "the plaintext record must be gone")
        assertEquals(1, legacy.deletes)
        assertEquals(MigrationMarker.Complete, journal.markers[NAME])
    }

    @Test
    fun theCompletionMarkerFollowsTheReadBackNotTheWrite() = runTest {
        legacy.records[NAME] = plaintext
        // The vault stores something it will not hand back identically: a truncated or tampered write.
        vault.mangleWrites = true

        val outcome = migration().migrate(NAME)

        assertEquals(MigrationOutcome.Failed(NAME, VaultState.Corrupt), outcome)
        assertNull(journal.markers[NAME], "no marker may claim a record that does not read back")
        assertEquals(plaintext.toList(), legacy.records.getValue(NAME).toList(), "the old record must survive a failed migration")
        assertEquals(0, legacy.deletes)
    }

    @Test
    fun aRefusedSealLeavesTheLegacyRecordAndWritesNoMarker() = runTest {
        legacy.records[NAME] = plaintext
        vault.refuseWith = VaultState.Locked

        val outcome = migration().migrate(NAME)

        assertEquals(MigrationOutcome.Failed(NAME, VaultState.Locked), outcome)
        assertTrue(plaintext.contentEquals(legacy.records.getValue(NAME)))
        assertEquals(0, legacy.deletes)
        assertTrue(journal.markers.isEmpty())
    }

    @Test
    fun anInterruptionAfterTheSealKeepsBothCopiesAndTheMarkerAbsent() = runTest {
        legacy.records[NAME] = plaintext

        val outcome = migration(stopAfter = MigrationCheckpoint.AfterVaultWrite).migrate(NAME)

        assertEquals(MigrationOutcome.Interrupted(NAME, MigrationCheckpoint.AfterVaultWrite), outcome)
        assertNull(journal.markers[NAME])
        assertTrue(plaintext.contentEquals(legacy.records.getValue(NAME)), "the old copy is still the fallback")
        assertTrue(vault.stored.containsKey(NAME), "the new copy is already sealed and will be reused as is")
    }

    @Test
    fun theRunAfterAnInterruptionBeforeTheDeleteSealsAgainAndFinishes() = runTest {
        legacy.records[NAME] = plaintext
        migration(stopAfter = MigrationCheckpoint.AfterVaultWrite).migrate(NAME)
        val writesAfterInterruption = vault.writes

        val outcome = migration().migrate(NAME)

        assertEquals(MigrationOutcome.Migrated(NAME), outcome)
        assertEquals(writesAfterInterruption + 1, vault.writes, "a resumed run seals once more, because the seal is the cheap, repeatable half")
        assertNull(legacy.records[NAME])
        assertEquals(MigrationMarker.Complete, journal.markers[NAME])
    }

    @Test
    fun anInterruptionAfterTheDeleteResumesInsteadOfMigratingAgain() = runTest {
        legacy.records[NAME] = plaintext
        migration(stopAfter = MigrationCheckpoint.AfterLegacyDelete).migrate(NAME)

        assertNull(legacy.records[NAME], "the destructive step happened")
        assertEquals(MigrationMarker.Pending, journal.markers[NAME], "intent was durable before it")
        assertIs<ProtectedSecretRead.Available>(vault.read(NAME))

        val resumed = migration().migrate(NAME)

        assertEquals(MigrationOutcome.Resumed(NAME), resumed)
        assertEquals(MigrationMarker.Complete, journal.markers[NAME])
    }

    @Test
    fun aCompletedClassIsNotSealedAgainEvenIfALegacyRecordReappears() = runTest {
        legacy.records[NAME] = plaintext
        migration().migrate(NAME)
        val writes = vault.writes
        // A downgrade, a restored file, or a second writer: the legacy row is back.
        legacy.records[NAME] = plaintext

        val outcome = migration().migrate(NAME)

        assertEquals(MigrationOutcome.AlreadyMigrated(NAME), outcome)
        assertEquals(writes, vault.writes, "a completed migration does not re-seal, and does not resurrect the deleted record")
        assertEquals(plaintext.toList(), legacy.records.getValue(NAME).toList())
    }

    @Test
    fun anInstallationThatNeverHadTheSecretIsNotAFailure() = runTest {
        val outcome = migration().migrate(NAME)

        assertEquals(MigrationOutcome.NothingToMigrate(NAME), outcome)
        assertTrue(journal.markers.isEmpty(), "nothing was attempted, so nothing is claimed")
        assertEquals(0, vault.writes)
    }

    @Test
    fun aLockedVaultDuringResumeReportsTheStateInsteadOfMarkingComplete() = runTest {
        legacy.records[NAME] = plaintext
        migration(stopAfter = MigrationCheckpoint.AfterLegacyDelete).migrate(NAME)
        vault.unreadable = VaultState.Locked

        val outcome = migration().migrate(NAME)

        assertEquals(MigrationOutcome.Failed(NAME, VaultState.Locked), outcome)
        assertEquals(MigrationMarker.Pending, journal.markers[NAME], "the marker stays where the last durable step left it")
        assertFalse(journal.markers[NAME] == MigrationMarker.Complete)
    }

    private fun migration(stopAfter: MigrationCheckpoint? = null): SecretClassMigration =
        SecretClassMigration(vault, legacy, journal, StopAfter(stopAfter))

    private class StopAfter(private val checkpoint: MigrationCheckpoint?) : MigrationHooks {
        override fun reached(checkpoint: MigrationCheckpoint): Boolean = checkpoint != this.checkpoint
    }

    private class FakeVault : ProtectedSecretVault {

        val stored = mutableMapOf<String, ByteArray>()
        var refuseWith: VaultState? = null
        var unreadable: VaultState? = null
        var mangleWrites = false
        var writes = 0

        override suspend fun read(name: String): ProtectedSecretRead {
            unreadable?.let { return ProtectedSecretRead.Failed(it) }
            val bytes = stored[name] ?: return ProtectedSecretRead.Absent
            return ProtectedSecretRead.Available(SecretMaterial(bytes))
        }

        override suspend fun write(name: String, material: SecretMaterial): ProtectedSecretWrite {
            refuseWith?.let { return ProtectedSecretWrite.Refused(it) }
            writes++
            val payload = material.bytes()
            stored[name] = if (mangleWrites) ByteArray(payload.size) { (payload[it].toInt() xor 0x01).toByte() } else payload
            return ProtectedSecretWrite.Stored
        }

        override suspend fun delete(name: String) {
            stored.remove(name)
        }
    }

    private class FakeLegacy : LegacySecretSource {

        val records = mutableMapOf<String, ByteArray>()
        var deletes = 0

        override suspend fun read(name: String): ByteArray? = records[name]?.copyOf()

        override suspend fun delete(name: String) {
            deletes++
            records.remove(name)
        }
    }

    private class FakeJournal : MigrationJournal {

        val markers = mutableMapOf<String, MigrationMarker>()

        override suspend fun marker(name: String): MigrationMarker? = markers[name]

        override suspend fun mark(name: String, marker: MigrationMarker) {
            markers[name] = marker
        }
    }

    private companion object {
        const val NAME = "legacy:e2ee_identity"
    }
}
