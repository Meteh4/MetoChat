@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.database.LocalTransactions
import com.metoly.metochat.core.database.dao.MlsFenceRecordDao
import com.metoly.metochat.core.database.entity.MlsStorageRecordEntity
import kotlinx.coroutines.CancellationException

/** A single authenticated snapshot. The opaque token is only a compare operand, not a lease. */
internal class MlsProtectedFenceSnapshot internal constructor(
    private val owner: String,
    private val key: String,
    envelope: ByteArray,
    payload: ByteArray,
) {
    private val expected = envelope.copyOf()
    private val content = payload.copyOf()

    fun copyPayload(): ByteArray = content.copyOf()

    internal fun belongsTo(ownerId: String): Boolean = owner == ownerId
    internal fun recordKey(): String = key
    internal fun copyExpected(): ByteArray = expected.copyOf()

    /** Clears the caller-owned copy. Does not delete or release the durable fence. */
    fun clear() {
        expected.fill(0)
        content.fill(0)
    }
}

internal sealed interface MlsProtectedFenceRead {
    /** Only a point-in-time observation; a create or another operation may already be in flight. */
    data object Missing : MlsProtectedFenceRead
    data class Present(val snapshot: MlsProtectedFenceSnapshot) : MlsProtectedFenceRead
    /** Includes malformed/unreadable records, owner changes, and database or vault failures. */
    data object Unavailable : MlsProtectedFenceRead
}

internal sealed interface MlsProtectedFenceWrite {
    data object Applied : MlsProtectedFenceWrite
    /** Another record or token already won; this is not permission to continue. */
    data object Conflict : MlsProtectedFenceWrite
    /** Invalid input was refused before any write. */
    data object InvalidInput : MlsProtectedFenceWrite
    /** Outcome may be unknown, including an exception after a committed write. */
    data object Unavailable : MlsProtectedFenceWrite
}

/**
 * Protected insert-if-absent and compare-exchange primitives for a future group-Commit fence.
 *
 * The reserved namespace is distinct from native OpenMLS labels. The bytes are authenticated via
 * [ProtectedRecordStore] and only encrypted envelopes reach Room. This class does not reserve an
 * MLS operation, serialize a native candidate, define phases, gate callers, or recover a Commit;
 * it is deliberately not wired to the recovery coordinator. A missing row is not proof that a
 * past attempt was not accepted. Database restore/rollback, sign-out races and old clients remain
 * outside this compare-exchange contract.
 */
internal class MlsProtectedFenceStore(
    private val records: ProtectedRecordStore,
    private val dao: MlsFenceRecordDao,
    private val transactions: LocalTransactions,
    private val ownerId: () -> String?,
) {
    suspend fun read(deviceId: String, conversationId: String): MlsProtectedFenceRead {
        val key = address(deviceId, conversationId) ?: return MlsProtectedFenceRead.Unavailable
        val owner = currentOwner() ?: return MlsProtectedFenceRead.Unavailable
        return try {
            val rows = dao.rows(owner, LABEL, key)
            if (currentOwner() != owner) return MlsProtectedFenceRead.Unavailable
            if (rows.isEmpty()) return MlsProtectedFenceRead.Missing
            val row = rows.singleOrNull() ?: return MlsProtectedFenceRead.Unavailable
            if (row.itemIndex != 0L || row.schemaGeneration != MLS_STORAGE_SCHEMA_GENERATION) {
                return MlsProtectedFenceRead.Unavailable
            }
            when (val opened = records.open(context(owner, key), row.ciphertext)) {
                is ProtectedRecordUnseal.Plaintext -> {
                    try {
                        if (currentOwner() != owner || opened.bytes.isEmpty() || opened.bytes.size > MAX_PAYLOAD_BYTES) {
                            MlsProtectedFenceRead.Unavailable
                        } else {
                            MlsProtectedFenceRead.Present(MlsProtectedFenceSnapshot(owner, key, row.ciphertext, opened.bytes))
                        }
                    } finally {
                        opened.bytes.fill(0)
                    }
                }
                else -> MlsProtectedFenceRead.Unavailable
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            MlsProtectedFenceRead.Unavailable
        }
    }

    suspend fun create(deviceId: String, conversationId: String, payload: ByteArray): MlsProtectedFenceWrite {
        val key = address(deviceId, conversationId) ?: return MlsProtectedFenceWrite.InvalidInput
        if (payload.isEmpty() || payload.size > MAX_PAYLOAD_BYTES) return MlsProtectedFenceWrite.InvalidInput
        val owner = currentOwner() ?: return MlsProtectedFenceWrite.Unavailable
        return write(owner, key, payload) { envelope ->
            transactions.write transaction@{
                if (currentOwner() != owner) return@transaction MlsProtectedFenceWrite.Unavailable
                if (dao.rows(owner, LABEL, key).isNotEmpty()) return@transaction MlsProtectedFenceWrite.Conflict
                val row = MlsStorageRecordEntity(owner, LABEL, key, 0L, MLS_STORAGE_SCHEMA_GENERATION, envelope)
                if (dao.insertIfAbsent(row) >= 0L) MlsProtectedFenceWrite.Applied else MlsProtectedFenceWrite.Conflict
            }
        }
    }

    suspend fun replace(snapshot: MlsProtectedFenceSnapshot, payload: ByteArray): MlsProtectedFenceWrite {
        if (payload.isEmpty() || payload.size > MAX_PAYLOAD_BYTES) return MlsProtectedFenceWrite.InvalidInput
        val owner = currentOwner() ?: return MlsProtectedFenceWrite.Unavailable
        if (!snapshot.belongsTo(owner)) return MlsProtectedFenceWrite.Unavailable
        val key = snapshot.recordKey()
        val expected = snapshot.copyExpected()
        try {
            // Never use a caller-provided comparison token without authenticating it under the
            // captured owner and address. A cleared, corrupted or wrong-context token fails closed.
            val prior = try {
                records.open(context(owner, key), expected)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return MlsProtectedFenceWrite.Unavailable
            }
            if (prior !is ProtectedRecordUnseal.Plaintext) return MlsProtectedFenceWrite.Unavailable
            val validPrior = prior.bytes.isNotEmpty() && prior.bytes.size <= MAX_PAYLOAD_BYTES
            prior.bytes.fill(0)
            if (!validPrior) return MlsProtectedFenceWrite.Unavailable
            return write(owner, key, payload) { envelope ->
                // The comparison token must change even when the payload stays the same. The
                // production seal uses a random IV; reject an immediate collision, not a history
                // rollback or replay of a much older database snapshot.
                if (envelope.contentEquals(expected)) return@write MlsProtectedFenceWrite.Unavailable
                val result = transactions.write transaction@{
                    if (currentOwner() != owner) return@transaction MlsProtectedFenceWrite.Unavailable
                    if (dao.replaceIfUnchanged(owner, LABEL, key, MLS_STORAGE_SCHEMA_GENERATION, expected, envelope) == 1) {
                        MlsProtectedFenceWrite.Applied
                    } else {
                        MlsProtectedFenceWrite.Conflict
                    }
                }
                if (result == MlsProtectedFenceWrite.Applied) transactions.checkpointAfterProtectedDelete()
                result
            }
        } finally {
            expected.fill(0)
        }
    }

    private suspend fun write(
        owner: String,
        key: String,
        payload: ByteArray,
        commit: suspend (ByteArray) -> MlsProtectedFenceWrite,
    ): MlsProtectedFenceWrite {
        val copied = payload.copyOf()
        return try {
            val envelope = when (val sealed = records.write(context(owner, key), copied)) {
                is ProtectedRecordSeal.Stored -> sealed.bytes
                else -> return MlsProtectedFenceWrite.Unavailable
            }
            commit(envelope)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            MlsProtectedFenceWrite.Unavailable
        } finally {
            copied.fill(0)
        }
    }

    private fun currentOwner(): String? = ownerId()?.takeIf { it.isNotBlank() }

    private fun context(owner: String, key: String): ProtectedRecordContext =
        ProtectedRecordContext(owner, LABEL, key, MLS_STORAGE_SCHEMA_GENERATION)

    private fun address(deviceId: String, conversationId: String): String? {
        if (deviceId.isBlank() || conversationId.isBlank()) return null
        // Replacement encoding of malformed UTF-16 could collapse distinct identifiers.
        val device: ByteArray
        val conversation: ByteArray
        try {
            device = deviceId.encodeToByteArray(throwOnInvalidSequence = true)
            conversation = conversationId.encodeToByteArray(throwOnInvalidSequence = true)
        } catch (_: Exception) {
            return null
        }
        if (device.size > MAX_ADDRESS_BYTES || conversation.size > MAX_ADDRESS_BYTES) return null
        // Two-byte lengths are sufficient because both address parts are capped at 128 bytes.
        return canonicalMlsStorageComponent(
            byteArrayOf((device.size ushr 8).toByte(), device.size.toByte()) + device +
                byteArrayOf((conversation.size ushr 8).toByte(), conversation.size.toByte()) + conversation,
        )
    }

    private companion object {
        // Native primitive labels are always lower-case hex, so this is outside their address space.
        const val LABEL = ":metochat:group-commit-fence:v1"
        const val MAX_ADDRESS_BYTES = 128
        const val MAX_PAYLOAD_BYTES = 64 * 1024
    }
}
