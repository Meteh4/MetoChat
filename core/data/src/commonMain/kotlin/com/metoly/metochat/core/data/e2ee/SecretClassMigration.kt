@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

/**
 * Where a class migration stands, as durable state rather than as an assumption (P01-011).
 *
 * Two markers and no third: [Pending] means the new record exists and the old one may or may not — the state an interruption anywhere between
 * "sealed" and "deleted" leaves behind, which is recoverable in both directions. [Complete] means the new record was **read back** and matched.
 */
internal enum class MigrationMarker {
    Pending,
    Complete,
}

/** The durable answer to "has this class been migrated", kept by the caller's own storage (a row, a file, a preference — not by this class). */
internal interface MigrationJournal {

    /** `null` when nothing was ever attempted, which is a different answer from [MigrationMarker.Pending]. */
    suspend fun marker(name: String): MigrationMarker?

    suspend fun mark(name: String, marker: MigrationMarker)
}

/**
 * The plaintext side of a migration: today's `MetadataCryptoKeyStore` and its callers (P01-019).
 *
 * Written as an interface, not as a reference, so the class doing the migration cannot read the legacy store *and* quietly keep writing to it.
 */
internal interface LegacySecretSource {

    suspend fun read(name: String): ByteArray?

    suspend fun delete(name: String)
}

/** The two instants an interruption matters, named so a host test can stand at them. */
internal enum class MigrationCheckpoint {
    AfterVaultWrite,
    AfterLegacyDelete,
}

/**
 * A seam for the one thing a host test cannot do: kill the process between two writes.
 *
 * `false` means "the process died here" — nothing after this line runs and nothing is unwound, which is exactly what a crash does. Production
 * passes [None] and the seam costs nothing.
 */
internal interface MigrationHooks {

    fun reached(checkpoint: MigrationCheckpoint): Boolean = true

    data object None : MigrationHooks
}

/** What a migration attempt did, in the terms the caller has to branch on. */
internal sealed interface MigrationOutcome {

    /** The secret moved: sealed, read back, and the old record deleted. */
    data class Migrated(val name: String) : MigrationOutcome

    /** An earlier run sealed the secret and deleted the old record but did not get to write the marker; this run finished it. */
    data class Resumed(val name: String) : MigrationOutcome

    /** Nothing to do, proven by the marker rather than by a missing record. */
    data class AlreadyMigrated(val name: String) : MigrationOutcome

    /** There was no legacy record and no sealed one: a first run on this installation. Not a failure, and not a licence to invent a secret. */
    data class NothingToMigrate(val name: String) : MigrationOutcome

    /** The process stopped at [checkpoint]. The next run continues from the durable state, not from memory. */
    data class Interrupted(val name: String, val checkpoint: MigrationCheckpoint) : MigrationOutcome

    /** The vault would not take it, or would not give it back. **The old record is untouched.** */
    data class Failed(val name: String, val state: VaultState) : MigrationOutcome
}

/**
 * Moves one class of legacy plaintext secret into the vault, so that an interruption leaves either the old record or the committed new one
 * (P01-011), and so that the completion marker is written only after the new record has been read back (P01-024).
 *
 * The ordering is the whole class:
 *
 * 1. **seal** into the vault;
 * 2. **read it back and compare** — a write that cannot be read is not a migration, and the marker must not claim otherwise;
 * 3. **mark `Pending`** — durable intent, before anything is destroyed;
 * 4. **delete the legacy record**;
 * 5. **mark `Complete`**.
 *
 * Every crash point therefore leaves a state this class can finish from: after (1) or (2) the old record is still there and the marker is absent, so
 * the next run simply redoes the seal; after (3) or (4) the old record is gone and the new one verified, so the next run finds no legacy record, reads
 * the sealed one, and marks it complete. **There is no ordering in which the only copy is a half-deleted one.**
 */
internal class SecretClassMigration(
    private val vault: ProtectedSecretVault,
    private val legacy: LegacySecretSource,
    private val journal: MigrationJournal,
    private val hooks: MigrationHooks = MigrationHooks.None,
) {

    suspend fun migrate(name: String): MigrationOutcome {
        if (journal.marker(name) == MigrationMarker.Complete) return MigrationOutcome.AlreadyMigrated(name)

        val legacyBytes = legacy.read(name)
        try {
            if (legacyBytes == null) return finishWithoutALegacyRecord(name)

            val material = SecretMaterial(legacyBytes)
            try {
                when (val written = vault.write(name, material)) {
                    is ProtectedSecretWrite.Refused -> return MigrationOutcome.Failed(name, written.state)
                    ProtectedSecretWrite.Stored -> Unit
                }

                if (!hooks.reached(MigrationCheckpoint.AfterVaultWrite)) {
                    return MigrationOutcome.Interrupted(name, MigrationCheckpoint.AfterVaultWrite)
                }

                // P01-024: the marker may only follow a record that can be read back and matches. A sealed-but-unreadable write is a failure, and the
                // legacy record stays exactly where it was.
                when (val readBack = vault.read(name)) {
                    is ProtectedSecretRead.Failed -> return MigrationOutcome.Failed(name, readBack.state)
                    ProtectedSecretRead.Absent -> return MigrationOutcome.Failed(name, VaultState.Corrupt)
                    is ProtectedSecretRead.Available ->
                        if (!readBack.material.bytes().contentEquals(legacyBytes)) return MigrationOutcome.Failed(name, VaultState.Corrupt)
                }

                // P01-011: intent is durable *before* the destructive step, so a crash from here is resumable rather than a lost secret.
                journal.mark(name, MigrationMarker.Pending)
                legacy.delete(name)

                if (!hooks.reached(MigrationCheckpoint.AfterLegacyDelete)) {
                    return MigrationOutcome.Interrupted(name, MigrationCheckpoint.AfterLegacyDelete)
                }

                journal.mark(name, MigrationMarker.Complete)
                return MigrationOutcome.Migrated(name)
            } finally {
                material.wipe()
            }
        } finally {
            // The plaintext that came out of the legacy store is worth no more than the copy in the vault.
            legacyBytes?.fill(0)
        }
    }

    /** No legacy record: either an interrupted run already deleted it, or there never was one. Only the vault can tell the two apart. */
    private suspend fun finishWithoutALegacyRecord(name: String): MigrationOutcome =
        when (val sealed = vault.read(name)) {
            is ProtectedSecretRead.Available -> {
                journal.mark(name, MigrationMarker.Complete)
                MigrationOutcome.Resumed(name)
            }
            is ProtectedSecretRead.Failed -> MigrationOutcome.Failed(name, sealed.state)
            ProtectedSecretRead.Absent -> MigrationOutcome.NothingToMigrate(name)
        }
}
