@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.database.dao.MetadataDao
import com.metoly.metochat.core.database.entity.MetadataEntity

/**
 * What a vault erase managed to prove (ADR 0082, P01-030).
 *
 * The vault is asked to delete names and then read them back, because "the delete call returned" is not the same claim as "the secret is gone" — and it is the second
 * claim the person signing out is making.
 */
internal sealed interface VaultEraseOutcome {

    /** Every name this erase knew about reads back as absent. */
    data object Complete : VaultEraseOutcome

    /** Names that still read back, or could not be verified. The handover must not proceed on this. */
    data class Incomplete(val remaining: List<String>) : VaultEraseOutcome

    /** The vault could not be opened at all: nothing could be deleted or verified. */
    data class Failed(val reason: String) : VaultEraseOutcome
}

/** Told about a name **before** the secret under it exists, so an erase can later be exhaustive (ADR 0082 §2). */
internal fun interface VaultNameRecorder {

    suspend fun record(name: String)
}

/** Deletes the protected secrets an account owns (P01-030). Seam, so the erase path can be tested without a keyring. */
internal fun interface VaultEraser {

    suspend fun erase(ownerId: String?): VaultEraseOutcome
}

/**
 * Erases the names recorded in the account's manifest (ADR 0082 §2) and verifies each deletion by reading the name back.
 *
 * Why a manifest: a platform keyring can be written and deleted by name but not listed, so the only way to be exhaustive is to have written down what was created. A
 * prefix scan can find the shaped names (`group-sender-key:`…) and will silently miss the next class stored under a fixed name — the failure mode this design exists to
 * prevent.
 *
 * **Missing manifest** = an installation that predates this change. The fixed names are still deleted, and the outcome says `Complete` only when nothing was left to
 * verify; the shaped classes cannot be enumerated at all, which is the reconciliation gap recorded on P01-030 rather than silently declared clean.
 */
internal class ManifestVaultEraser(
    private val vault: ProtectedSecretVault,
    private val metadata: MetadataDao,
) : VaultEraser {

    private val log = Logger.withTag("ManifestVaultEraser")

    override suspend fun erase(ownerId: String?): VaultEraseOutcome {
        // No departing account means nothing on this device was ever theirs; deleting by guess would touch a first-run device for no reason.
        if (ownerId == null) return VaultEraseOutcome.Complete
        val names = readManifest(ownerId).ifEmpty { FIXED_NAMES }
        val remaining = mutableListOf<String>()
        for (name in names) {
            val deleted = suspendRunCatching {
                vault.delete(name)
                // The delete call returning is not evidence; the read-back is.
                vault.read(name) !is ProtectedSecretRead.Absent
            }
                .onFailure { log.e { "Deleting a vault secret failed code=${MlsFailureCode.StorageUnavailable.value}" } }
                .getOrDefault(defaultValue = true)
            if (deleted) remaining += name
        }
        suspendRunCatching { metadata.delete(manifestKey(ownerId)) }
            .onFailure { log.w { "Removing the vault manifest failed code=${MlsFailureCode.StorageUnavailable.value}" } }
        return if (remaining.isEmpty()) VaultEraseOutcome.Complete else VaultEraseOutcome.Incomplete(remaining)
    }

    private suspend fun readManifest(ownerId: String): List<String> {
        val stored = suspendRunCatching { metadata.get(manifestKey(ownerId)) }
            .onFailure { log.w { "Reading the vault manifest failed code=${MlsFailureCode.StorageUnavailable.value}" } }
            .getOrNull()
            ?: return emptyList()
        return stored.split('\n').map(String::trim).filter(String::isNotEmpty)
    }

    internal companion object {

        /** One key per owner, holding the names that owner created (ADR 0082). */
        fun manifestKey(ownerId: String): String = "vault-manifest:$ownerId"

        /**
         * Names every account owns by construction, for an installation that has no manifest. Deliberately short: it is what can be *named* without enumeration.
         * The group-secret classes are named per (group, member) and cannot appear here — that is the reconciliation gap, not a list to grow by guessing.
         */
        val FIXED_NAMES: List<String> = listOf(RECORD_MASTER_KEY_NAME)
    }
}

/** Records a name in an owner's manifest **before** the secret is created, so a crash can only leave a name for a secret that does not exist (ADR 0082 §2). */
internal suspend fun recordVaultName(metadata: MetadataDao, ownerId: String, name: String) {
    val key = ManifestVaultEraser.manifestKey(ownerId)
    val current = metadata.get(key).orEmpty()
    val names = current.split('\n').map(String::trim).filter(String::isNotEmpty).toMutableSet()
    names.add(name)
    // Re-written even when nothing was added, deliberately. The manifest row is the only thing outside this
    // module can observe (`MetadataDao.observe`), and a sealed write under an **already listed** name is
    // precisely the event such a reader needs: a peer re-key updates `group-member-key:$groupId:$memberId`
    // in place, because that name carries no identity-key segment
    // (`PersistentGroupMemberKeyPins.kt:89`), so a membership-only write would leave the iOS notification
    // extension verifying against the previous pin while the vault already holds the new one (AUDIT-310).
    // `put` is an `@Upsert`, so the row is written with byte-identical content: a reader that compares
    // values sees no change, a reader that watches the table sees the touch. `readManifest` and this
    // function both parse through a `LinkedHashSet`, so the order the erase path depends on is preserved
    // and P01-030's exhaustive delete is untouched.
    metadata.put(MetadataEntity(key, names.joinToString("\n")))
}
