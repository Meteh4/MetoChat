@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.database.LocalTransactions
import com.metoly.metochat.core.database.dao.MlsStorageRecordDao
import com.metoly.metochat.core.database.entity.MlsStorageRecordEntity

/**
 * The protected-record schema generation used by the OpenMLS primitive layer.
 *
 * This is separate from OpenMLS's provider version. Changing the envelope/context shape requires a
 * new generation and an explicit migration; an old row is never decoded with the new context.
 */
// Generation 2 makes the binary-safe canonical address change explicit; generation 1 rows used the
// pre-bridge text contract and must not be opened under a different AAD projection.
internal const val MLS_STORAGE_SCHEMA_GENERATION: Int = 2

/** What an authenticated primitive read returned. */
internal sealed interface MlsStorageRead {

    /** One authenticated singleton value. The bytes are released only after the vault check passes. */
    class Value(val bytes: ByteArray) : MlsStorageRead

    /** No row exists for the current owner and logical key. */
    data object Missing : MlsStorageRead

    /** The row exists or the owner boundary cannot be used; no bytes are released. */
    data class Refused(val reason: MlsStorageRefusal) : MlsStorageRead
}

/** What a protected primitive mutation did. */
internal sealed interface MlsStorageMutation {

    /** The requested write, append, or delete completed in the Room transaction domain. */
    data object Applied : MlsStorageMutation

    /** The mutation was refused before plaintext or an unprotected row could be stored. */
    data class Refused(val reason: MlsStorageRefusal) : MlsStorageMutation
}

/** What prevented a value from crossing the vault boundary. */
internal sealed interface MlsStorageRefusal {

    /** No authenticated account is currently published by [ownerId]. */
    data object OwnerUnavailable : MlsStorageRefusal

    /** The record master key is absent; the primitive layer never invents one while writing MLS state. */
    data object NoMasterKey : MlsStorageRefusal

    /** The platform vault refused access. */
    data class Vault(val state: VaultState) : MlsStorageRefusal

    /** A row is too short or carries an envelope this build cannot interpret. */
    data object Unreadable : MlsStorageRefusal

    /** The envelope tag did not authenticate under the current owner/context. */
    data object NotAuthenticated : MlsStorageRefusal

    /** A row was written for another protected-record schema generation. */
    data class UnknownSchemaGeneration(val actual: Int) : MlsStorageRefusal

    /** The device or opaque GroupId cannot form a bounded group-state address. */
    data object InvalidAddress : MlsStorageRefusal
}

/** An authenticated append-list read. */
internal sealed interface MlsStorageListRead {

    /** Every returned item was authenticated before the list was released. */
    class Values(val bytes: List<ByteArray>) : MlsStorageListRead

    /** No append rows exist for the current owner and logical key. */
    data object Empty : MlsStorageListRead

    /** At least one row failed closed; no partial list is returned. */
    data class Refused(val reason: MlsStorageRefusal) : MlsStorageListRead
}

/**
 * The six shallow operations used by the future OpenMLS storage adapter.
 *
 * `read`/`write` address one singleton. `readList`/`append` address an ordered list at the same
 * `(label, key)` pair. `delete` removes that complete logical key. `deleteList` removes one
 * authenticated item from an append-list, matching the remove-item operation in the
 * `openmls_memory_storage` structural reference. The table receives only P01 protected envelopes;
 * this class never writes the caller's serialized OpenMLS bytes directly.
 *
 * Labels and keys are serialized OpenMLS bytes at this boundary. They are converted to canonical
 * lower-case hexadecimal only for the Room TEXT columns and for the authenticated record context;
 * the bytes are never decoded as text. The owner is resolved from the authenticated application
 * session rather than accepted as a method argument. A session transition therefore becomes
 * `OwnerUnavailable` instead of allowing a caller to select another account's namespace. Every
 * mutation runs through [transactions], and append's position allocation happens inside the same
 * write transaction as its row insert.
 */
/** One mutation inside a staged flush. Mirrors the Rust `StorageMutation` enum. */
internal data class MlsStorageBatchMutation(
    val kind: MlsStorageBatchKind,
    val label: ByteArray,
    val key: ByteArray,
    val value: ByteArray,
)

internal enum class MlsStorageBatchKind { Write, Append, Delete, DeleteItem }

/** Batch addresses after binary-safe canonicalization for Room and protected-record context. */
private data class CanonicalMlsStorageBatchMutation(
    val kind: MlsStorageBatchKind,
    val label: String,
    val key: String,
    val value: ByteArray,
)

internal class MlsStoragePrimitives(
    private val records: ProtectedRecordStore,
    private val dao: MlsStorageRecordDao,
    private val transactions: LocalTransactions,
    private val ownerId: () -> String?,
    private val schemaGeneration: Int = MLS_STORAGE_SCHEMA_GENERATION,
) {

    /** Reads and authenticates one singleton value. */
    suspend fun read(label: ByteArray, key: ByteArray): MlsStorageRead {
        val owner = currentOwner() ?: return MlsStorageRead.Refused(MlsStorageRefusal.OwnerUnavailable)
        val canonicalLabel = canonicalMlsStorageComponent(label)
        val canonicalKey = canonicalMlsStorageComponent(key)
        val row = dao.read(owner, canonicalLabel, canonicalKey) ?: return MlsStorageRead.Missing
        return when (val opened = openRow(owner, canonicalLabel, canonicalKey, row)) {
            is Opened.Value -> MlsStorageRead.Value(opened.bytes)
            is Opened.Refused -> MlsStorageRead.Refused(opened.reason)
        }
    }

    /** Reads and authenticates every row in an append-list; one bad row refuses the whole list. */
    suspend fun readList(label: ByteArray, key: ByteArray): MlsStorageListRead {
        val owner = currentOwner() ?: return MlsStorageListRead.Refused(MlsStorageRefusal.OwnerUnavailable)
        val canonicalLabel = canonicalMlsStorageComponent(label)
        val canonicalKey = canonicalMlsStorageComponent(key)
        val rows = dao.readList(owner, canonicalLabel, canonicalKey)
        if (rows.isEmpty()) return MlsStorageListRead.Empty

        val values = ArrayList<ByteArray>(rows.size)
        for (row in rows) {
            when (val opened = openRow(owner, canonicalLabel, canonicalKey, row)) {
                is Opened.Value -> values += opened.bytes
                is Opened.Refused -> {
                    values.forEach { it.fill(0) }
                    return MlsStorageListRead.Refused(opened.reason)
                }
            }
        }
        return MlsStorageListRead.Values(values)
    }

    /** Seals and replaces the singleton value at `(label, key)` atomically. */
    suspend fun write(label: ByteArray, key: ByteArray, plaintext: ByteArray): MlsStorageMutation {
        val owner = currentOwner() ?: return MlsStorageMutation.Refused(MlsStorageRefusal.OwnerUnavailable)
        val canonicalLabel = canonicalMlsStorageComponent(label)
        val canonicalKey = canonicalMlsStorageComponent(key)
        val envelope = when (val sealed = records.write(context(owner, canonicalLabel, canonicalKey), plaintext)) {
            is ProtectedRecordSeal.Stored -> sealed.bytes
            ProtectedRecordSeal.NoMasterKey -> return MlsStorageMutation.Refused(MlsStorageRefusal.NoMasterKey)
            is ProtectedRecordSeal.Refused -> return MlsStorageMutation.Refused(MlsStorageRefusal.Vault(sealed.state))
        }

        val result = transactions.write {
            writeEnvelope(owner, canonicalLabel, canonicalKey, envelope)
        }
        if (result is MlsStorageMutation.Applied) {
            transactions.checkpointAfterProtectedDelete()
        }
        return result
    }

    /**
     * Seals and replaces a singleton inside a transaction owned by a larger atomic commit.
     *
     * This is deliberately separate from [write]: calling [write] here would open a nested Room
     * transaction and could allow group state to commit independently of the canonical event and
     * dedupe rows. The caller must already be inside [LocalTransactions.write].
     */
    internal suspend fun writeWithinTransaction(
        label: ByteArray,
        key: ByteArray,
        plaintext: ByteArray,
    ): MlsStorageMutation {
        val owner = currentOwner() ?: return MlsStorageMutation.Refused(MlsStorageRefusal.OwnerUnavailable)
        val canonicalLabel = canonicalMlsStorageComponent(label)
        val canonicalKey = canonicalMlsStorageComponent(key)
        val envelope = when (val sealed = records.write(context(owner, canonicalLabel, canonicalKey), plaintext)) {
            is ProtectedRecordSeal.Stored -> sealed.bytes
            ProtectedRecordSeal.NoMasterKey -> return MlsStorageMutation.Refused(MlsStorageRefusal.NoMasterKey)
            is ProtectedRecordSeal.Refused -> return MlsStorageMutation.Refused(MlsStorageRefusal.Vault(sealed.state))
        }
        return writeEnvelope(owner, canonicalLabel, canonicalKey, envelope)
    }

    private suspend fun writeEnvelope(
        owner: String,
        canonicalLabel: String,
        canonicalKey: String,
        envelope: ByteArray,
    ): MlsStorageMutation {
        // `write` replaces a logical key, including any append rows left by a previous list use.
        dao.delete(owner, canonicalLabel, canonicalKey)
        dao.write(row(owner, canonicalLabel, canonicalKey, itemIndex = 0, envelope = envelope))
        return MlsStorageMutation.Applied
    }

    /** Seals and appends one item, allocating its index inside the same Room transaction. */
    suspend fun append(label: ByteArray, key: ByteArray, plaintext: ByteArray): MlsStorageMutation {
        val owner = currentOwner() ?: return MlsStorageMutation.Refused(MlsStorageRefusal.OwnerUnavailable)
        val canonicalLabel = canonicalMlsStorageComponent(label)
        val canonicalKey = canonicalMlsStorageComponent(key)
        val envelope = when (val sealed = records.write(context(owner, canonicalLabel, canonicalKey), plaintext)) {
            is ProtectedRecordSeal.Stored -> sealed.bytes
            ProtectedRecordSeal.NoMasterKey -> return MlsStorageMutation.Refused(MlsStorageRefusal.NoMasterKey)
            is ProtectedRecordSeal.Refused -> return MlsStorageMutation.Refused(MlsStorageRefusal.Vault(sealed.state))
        }

        transactions.write {
            val itemIndex = dao.nextItemIndex(owner, canonicalLabel, canonicalKey)
            dao.write(row(owner, canonicalLabel, canonicalKey, itemIndex, envelope))
        }
        return MlsStorageMutation.Applied
    }

    /** Hard-deletes the singleton or complete logical key. Missing keys are an idempotent success. */
    suspend fun delete(label: ByteArray, key: ByteArray): MlsStorageMutation {
        val owner = currentOwner() ?: return MlsStorageMutation.Refused(MlsStorageRefusal.OwnerUnavailable)
        val canonicalLabel = canonicalMlsStorageComponent(label)
        val canonicalKey = canonicalMlsStorageComponent(key)
        transactions.write { dao.delete(owner, canonicalLabel, canonicalKey) }
        transactions.checkpointAfterProtectedDelete()
        return MlsStorageMutation.Applied
    }

    /**
     * Authenticates list items and hard-deletes the first item equal to [plaintext].
     *
     * The comparison is made only in memory after opening the protected envelope. If any row fails
     * authentication, the transaction refuses without deleting a different row or returning a
     * partial success. An item that is not present is an idempotent success, as in the reference
     * memory provider.
     */
    suspend fun deleteList(label: ByteArray, key: ByteArray, plaintext: ByteArray): MlsStorageMutation {
        val owner = currentOwner() ?: return MlsStorageMutation.Refused(MlsStorageRefusal.OwnerUnavailable)
        val canonicalLabel = canonicalMlsStorageComponent(label)
        val canonicalKey = canonicalMlsStorageComponent(key)
        val result = transactions.write {
            val rows = dao.readList(owner, canonicalLabel, canonicalKey)
            var refusal: MlsStorageMutation.Refused? = null
            var matchingIndex: Long? = null
            for (row in rows) {
                when (val opened = openRow(owner, canonicalLabel, canonicalKey, row)) {
                    is Opened.Refused -> {
                        refusal = MlsStorageMutation.Refused(opened.reason)
                        break
                    }
                    is Opened.Value -> {
                        if (matchingIndex == null && opened.bytes.contentEquals(plaintext)) {
                            matchingIndex = row.itemIndex
                        }
                        // The caller gets no value from this operation; release the temporary copy
                        // immediately after the equality check.
                        opened.bytes.fill(0)
                    }
                }
            }
            val refusalResult = refusal
            if (refusalResult != null) {
                refusalResult
            } else {
                matchingIndex?.let { dao.deleteListItem(owner, canonicalLabel, canonicalKey, it) }
                MlsStorageMutation.Applied
            }
        }
        if (result is MlsStorageMutation.Applied) {
            transactions.checkpointAfterProtectedDelete()
        }
        return result
    }

    /**
     * Applies a whole staged flush inside one Room transaction (P04-007).
     *
     * Every other mutator on this class opens its own `transactions.write`. A staged flush issues many of them
     * back to back - a `delete` then a `write` then a series of `append`s per dirty key - so replaying a flush
     * through those methods means one committed transaction per record, and a process death between two of them
     * leaves the group half-advanced. The recovery fence catches that, but catching it is not the same as not
     * having it.
     *
     * When [transactions] rolls back on exceptions, a refusal during the batch aborts earlier mutations.
     * Append-index allocation is inside the same transaction as the row write. This method is not wired to
     * the native bridge; a Kotlin transaction alone does not make a native flush atomic.
     *
     * Returns the first refusal, or [MlsStorageMutation.Applied] when the batch committed. An exception during
     * the post-commit checkpoint is an uncertain outcome, not evidence that the writes rolled back.
     */
    internal suspend fun applyBatch(mutations: List<MlsStorageBatchMutation>): MlsStorageMutation {
        val owner = currentOwner() ?: return MlsStorageMutation.Refused(MlsStorageRefusal.OwnerUnavailable)
        val canonical = mutations.map { mutation ->
            CanonicalMlsStorageBatchMutation(
                kind = mutation.kind,
                label = canonicalMlsStorageComponent(mutation.label),
                key = canonicalMlsStorageComponent(mutation.key),
                value = mutation.value,
            )
        }
        val containsDeletion = canonical.any { mutation ->
            mutation.kind == MlsStorageBatchKind.Delete || mutation.kind == MlsStorageBatchKind.DeleteItem ||
                mutation.kind == MlsStorageBatchKind.Write
        }
        // Sealing happens before the transaction: the vault is not the database, and sealing inside would hold
        // the write lock across a key-store call.
        val sealed = mutableListOf<Pair<CanonicalMlsStorageBatchMutation, ByteArray?>>()
        for (mutation in canonical) {
            if (mutation.kind == MlsStorageBatchKind.Delete || mutation.kind == MlsStorageBatchKind.DeleteItem) {
                sealed += mutation to null
                continue
            }
            val envelope = when (
                val result = records.write(context(owner, mutation.label, mutation.key), mutation.value)
            ) {
                is ProtectedRecordSeal.Stored -> result.bytes
                ProtectedRecordSeal.NoMasterKey -> return MlsStorageMutation.Refused(MlsStorageRefusal.NoMasterKey)
                is ProtectedRecordSeal.Refused -> return MlsStorageMutation.Refused(MlsStorageRefusal.Vault(result.state))
            }
            sealed += mutation to envelope
        }
        // Returning a refusal from the transaction would commit prior mutations. Throw a private
        // sentinel instead, then translate it only after Room has rolled the transaction back.
        val result = try {
            transactions.write {
                for ((mutation, envelope) in sealed) {
                    when (mutation.kind) {
                        MlsStorageBatchKind.Delete -> {
                            dao.delete(owner, mutation.label, mutation.key)
                        }
                        MlsStorageBatchKind.Write -> {
                            dao.delete(owner, mutation.label, mutation.key)
                            dao.write(row(owner, mutation.label, mutation.key, itemIndex = 0, envelope!!))
                        }
                        MlsStorageBatchKind.Append -> {
                            val index = dao.nextItemIndex(owner, mutation.label, mutation.key)
                            dao.write(row(owner, mutation.label, mutation.key, index, envelope!!))
                        }
                        MlsStorageBatchKind.DeleteItem -> {
                            val rows = dao.readList(owner, mutation.label, mutation.key)
                            var matching: Long? = null
                            for (row in rows) {
                                when (val opened = openRow(owner, mutation.label, mutation.key, row)) {
                                    is Opened.Refused -> throw MlsStorageBatchAbort(opened.reason)
                                    is Opened.Value -> {
                                        if (matching == null && opened.bytes.contentEquals(mutation.value)) {
                                            matching = row.itemIndex
                                        }
                                        opened.bytes.fill(0)
                                    }
                                }
                            }
                            matching?.let { dao.deleteListItem(owner, mutation.label, mutation.key, it) }
                        }
                    }
                }
                MlsStorageMutation.Applied
            }
        } catch (aborted: MlsStorageBatchAbort) {
            MlsStorageMutation.Refused(aborted.reason)
        }
        // A checkpoint failure occurs after commit and is not evidence of rollback.
        if (result is MlsStorageMutation.Applied && containsDeletion) {
            transactions.checkpointAfterProtectedDelete()
        }
        return result
    }

    private class MlsStorageBatchAbort(val reason: MlsStorageRefusal) : Exception()

    private fun currentOwner(): String? = ownerId()?.takeIf { it.isNotBlank() }

    private fun context(owner: String, label: String, key: String): ProtectedRecordContext =
        ProtectedRecordContext(
            ownerId = owner,
            label = label,
            recordKey = key,
            schemaGeneration = schemaGeneration,
        )

    private fun row(owner: String, label: String, key: String, itemIndex: Long, envelope: ByteArray) =
        MlsStorageRecordEntity(
            ownerId = owner,
            label = label,
            recordKey = key,
            itemIndex = itemIndex,
            schemaGeneration = schemaGeneration,
            ciphertext = envelope,
        )

    private suspend fun openRow(
        owner: String,
        label: String,
        key: String,
        row: MlsStorageRecordEntity,
    ): Opened {
        if (row.schemaGeneration != schemaGeneration) {
            return Opened.Refused(MlsStorageRefusal.UnknownSchemaGeneration(row.schemaGeneration))
        }
        return when (val opened = records.open(context(owner, label, key), row.ciphertext)) {
            is ProtectedRecordUnseal.Plaintext -> Opened.Value(opened.bytes)
            ProtectedRecordUnseal.NoMasterKey -> Opened.Refused(MlsStorageRefusal.NoMasterKey)
            is ProtectedRecordUnseal.Refused -> Opened.Refused(MlsStorageRefusal.Vault(opened.state))
            ProtectedRecordUnseal.NotAuthenticated -> Opened.Refused(MlsStorageRefusal.NotAuthenticated)
            ProtectedRecordUnseal.Unreadable -> Opened.Refused(MlsStorageRefusal.Unreadable)
        }
    }

    private sealed interface Opened {
        class Value(val bytes: ByteArray) : Opened
        class Refused(val reason: MlsStorageRefusal) : Opened
    }
}
