@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.CryptoKeyStore
import com.metoly.metochat.core.crypto.KeyStoreRead
import com.metoly.metochat.core.crypto.KeyStoreUnreadable
import com.metoly.metochat.core.crypto.StatefulCryptoKeyStore

/**
 * A [CryptoKeyStore] that seals the names it is given and leaves the rest alone (P01-012, P01-019).
 *
 * Two things this class exists to make impossible:
 *
 * - **A fallback write.** When the vault refuses — locked, corrupt, unavailable — there is nowhere else to put the value, and this class does not invent one. It
 *   throws, because [CryptoKeyStore.write] returns `Unit` and a silent refusal would mean an identity that exists only in memory.
 * - **A silent `null`.** [readState] carries the vault's answer through to [CryptoPlatform], which is what makes it possible to refuse instead of regenerate on a
 *   device that is merely locked.
 *
 * Names outside [sealedNames] and [sealedPrefixes] are plain: this is a migration boundary, not a rewrite, and a class moves into the vault one name at a time
 * (P01-011).
 *
 * Group sender keys and member pins are named per (group, member) — `group-sender-key:…`, `group-member-key:…` — so they are sealed by **prefix**: a set of exact
 * names cannot describe a class whose name contains the data (P01-014).
 */
/** Names of the group-secret class: a sender key is named per (group, sender, identity) and a pin per (group, member), so the class is sealed by prefix (P01-014). */
internal val GROUP_SECRET_PREFIXES: Set<String> = setOf("group-sender-key:", "group-member-key:")

internal class VaultCryptoKeyStore(
    private val vault: ProtectedSecretVault,
    private val sealedNames: Set<String>,
    private val plain: CryptoKeyStore,
    private val journal: MigrationJournal,
    private val sealedPrefixes: Set<String> = emptySet(),
    /**
     * Told every sealed name before it is written (P01-030, ADR 0082 §2). This is the **single** place every vault-sealed name passes through, which is why the
     * manifest is recorded here and not at each caller: a call site that forgets would produce a secret nothing can ever name again, and nothing would notice until a
     * sign-out left it behind.
     */
    private val recorded: VaultNameRecorder? = null,
) : StatefulCryptoKeyStore {

    private fun isSealed(name: String): Boolean = name in sealedNames || sealedPrefixes.any { name.startsWith(it) }

    override suspend fun read(name: String): String? = when (val state = readState(name)) {
        is KeyStoreRead.Value -> state.value
        KeyStoreRead.Absent, is KeyStoreRead.Unreadable -> null
    }

    override suspend fun readState(name: String): KeyStoreRead {
        if (!isSealed(name)) return plain.read(name)?.let { KeyStoreRead.Value(it) } ?: KeyStoreRead.Absent
        return when (val result = vault.read(name)) {
            is ProtectedSecretRead.Available -> KeyStoreRead.Value(result.material.bytes().decodeToString())
            is ProtectedSecretRead.Failed -> KeyStoreRead.Unreadable(result.state.unreadable())
            // Nothing sealed under this name. That is either a device that never had it, or one whose record is still in the
            // legacy store — and the read that needs the value is a good moment to move it (P01-011, P01-012).
            ProtectedSecretRead.Absent -> migrateThenRead(name)
        }
    }

    /**
     * Moves [name] out of the plain store on first use, or reports why it cannot.
     *
     * The ordering is [SecretClassMigration]'s and not this class's: seal, read it back, mark `Pending`, delete the legacy record, mark `Complete`. So a locked vault
     * leaves the legacy record **exactly where it was** and reports `Locked`, which is what stops a migration from being the thing that loses a key.
     */
    private suspend fun migrateThenRead(name: String): KeyStoreRead {
        if (plain.read(name) == null) return KeyStoreRead.Absent
        return when (val outcome = SecretClassMigration(vault, PlainLegacySource(plain), journal).migrate(name)) {
            is MigrationOutcome.Migrated, is MigrationOutcome.Resumed -> sealedValue(name)
            is MigrationOutcome.AlreadyMigrated -> sealedValue(name)
            is MigrationOutcome.Failed -> KeyStoreRead.Unreadable(outcome.state.unreadable())
            is MigrationOutcome.Interrupted -> sealedValue(name)
            is MigrationOutcome.NothingToMigrate -> KeyStoreRead.Absent
        }
    }

    private suspend fun sealedValue(name: String): KeyStoreRead = when (val result = vault.read(name)) {
        is ProtectedSecretRead.Available -> KeyStoreRead.Value(result.material.bytes().decodeToString())
        ProtectedSecretRead.Absent -> KeyStoreRead.Absent
        is ProtectedSecretRead.Failed -> KeyStoreRead.Unreadable(result.state.unreadable())
    }

    private class PlainLegacySource(private val store: CryptoKeyStore) : LegacySecretSource {

        override suspend fun read(name: String): ByteArray? = store.read(name)?.encodeToByteArray()

        override suspend fun delete(name: String) {
            store.delete(name)
        }
    }

    override suspend fun write(name: String, value: String) {
        writeState(name, value)
    }

    override suspend fun writeState(name: String, value: String) {
        if (!isSealed(name)) return plain.write(name, value)
        // Recorded before the secret exists: a crash between the two may leave a name for a secret that was never written (harmless), never a secret nobody could name.
        recorded?.record(name)
        when (val wrote = vault.write(name, SecretMaterial(value.encodeToByteArray()))) {
            ProtectedSecretWrite.Stored -> Unit
            is ProtectedSecretWrite.Refused -> throw IllegalStateException("The vault refused to seal $name: ${wrote.state}")
        }
    }

    /**
     * Deletes **both** sides of a sealed name.
     *
     * The legacy row is the same class of secret — a migration source, never a second copy — so deleting only the sealed one would let the next read migrate the old
     * row straight back, and a sign-out would leave the identity it just removed sitting in the plaintext table (P01-019, found by the source inspection this box asks
     * for).
     */
    override suspend fun delete(name: String) {
        if (!isSealed(name)) return plain.delete(name)
        vault.delete(name)
        plain.delete(name)
    }

    private fun VaultState.unreadable(): KeyStoreUnreadable = when (this) {
        VaultState.Locked -> KeyStoreUnreadable.Locked
        VaultState.Corrupt, VaultState.OwnerMismatch -> KeyStoreUnreadable.Corrupt
        VaultState.Unavailable -> KeyStoreUnreadable.Unavailable
    }
}
