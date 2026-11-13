@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.database.LocalTransactions
import com.metoly.metochat.core.database.dao.MlsStorageRecordDao
import com.metoly.metochat.core.database.entity.MlsStorageRecordEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class MlsAtomicCommitTest {

    @Test
    fun stateMessageAndDedupeAreWrittenInOneTransactionAndInOrder() = runTest {
        val log = mutableListOf<String>()
        val transactions = RecordingTransactions(log)
        val store = RecordingAtomicStore(log)
        val coordinator = coordinator(transactions, store)

        assertEquals(MlsAtomicCommitResult.Applied, coordinator.commit(request()))
        assertEquals(1, transactions.writes)
        assertEquals(listOf("state", "message", "dedupe"), log)
        assertTrue(store.receivedGroupAccess)
    }

    @Test
    fun messageRefusalRollsBackTheStatePartAndNeverLeavesAmarker() = runTest {
        val log = mutableListOf<String>()
        val transactions = RecordingTransactions(log)
        val store = RecordingAtomicStore(log).also {
            it.refusedPart = MlsAtomicCommitPart.CanonicalMessage
        }
        val result = coordinator(transactions, store).commit(request())

        assertEquals(
            MlsAtomicCommitResult.Refused(
                MlsAtomicCommitRefusal.Write(
                    MlsAtomicCommitPart.CanonicalMessage,
                    MlsAtomicCommitWriteRefusal.ConstraintViolation,
                ),
            ),
            result,
        )
        assertEquals(1, transactions.writes)
        assertTrue(log.isEmpty(), "the transaction must roll back the earlier group-state write")
    }

    @Test
    fun dedupeRefusalRollsBackStateAndCanonicalMessageTogether() = runTest {
        val log = mutableListOf<String>()
        val transactions = RecordingTransactions(log)
        val store = RecordingAtomicStore(log).also {
            it.refusedPart = MlsAtomicCommitPart.DedupeMarker
        }
        val result = coordinator(transactions, store).commit(request())

        assertEquals(
            MlsAtomicCommitResult.Refused(
                MlsAtomicCommitRefusal.Write(
                    MlsAtomicCommitPart.DedupeMarker,
                    MlsAtomicCommitWriteRefusal.AlreadyExists,
                ),
            ),
            result,
        )
        assertTrue(log.isEmpty(), "a marker conflict must not leave state or message effects committed")
    }

    @Test
    fun invalidCrossGroupMessageRefusesBeforeOpeningAWriteTransaction() = runTest {
        val log = mutableListOf<String>()
        val transactions = RecordingTransactions(log)
        val store = RecordingAtomicStore(log)
        val groupId = byteArrayOf(1, 2, 3)
        val invalid = request(groupId = groupId, messageGroupId = byteArrayOf(9))

        assertEquals(
            MlsAtomicCommitResult.Refused(MlsAtomicCommitRefusal.InvalidInput),
            coordinator(transactions, store).commit(invalid),
        )
        assertEquals(0, transactions.writes)
        assertTrue(log.isEmpty())
    }

    private suspend fun coordinator(
        transactions: RecordingTransactions,
        store: RecordingAtomicStore,
    ): MlsAtomicCommitCoordinator = MlsAtomicCommitCoordinator(
        groupState = MlsGroupStateStorage(primitive()),
        transactions = transactions,
        store = store,
    )

    private fun request(
        groupId: ByteArray = byteArrayOf(1, 2, 3),
        messageGroupId: ByteArray = groupId,
    ): MlsAtomicCommitRequest {
        val message = MlsCanonicalMessageRecord(
            conversationId = "conversation-a",
            canonicalId = "canonical-1",
            eventKind = "application",
            epoch = 4,
            groupId = messageGroupId,
            ciphertext = byteArrayOf(7, 8, 9),
            authenticatedData = byteArrayOf(6),
        )
        return MlsAtomicCommitRequest(
            localDeviceId = "device-a",
            groupId = groupId,
            serializedGroupState = MlsSerializedGroupState(byteArrayOf(5, 4, 3)),
            canonicalMessage = message,
            dedupeMarker = MlsDedupeMarker(
                canonicalId = "canonical-1",
                groupId = groupId,
                digest = ByteArray(32) { 1 },
            ),
        )
    }

    private companion object {
        suspend fun primitive(): MlsStoragePrimitives = MlsStoragePrimitives(
            records = ProtectedRecordStore(
                vault = InMemorySecretVault(),
                crypto = CryptoPlatform(),
            ),
            dao = NoopMlsStorageRecordDao,
            transactions = NoopTransactions,
            ownerId = { "owner-a" },
        )
    }
}

private class RecordingTransactions(
    private val log: MutableList<String>,
) : LocalTransactions {
    var writes: Int = 0

    override suspend fun <R> write(block: suspend () -> R): R {
        writes++
        val before = log.toList()
        return try {
            block()
        } catch (failure: Throwable) {
            log.clear()
            log += before
            throw failure
        }
    }
}

private class RecordingAtomicStore(
    private val log: MutableList<String>,
) : MlsAtomicCommitStore {
    var refusedPart: MlsAtomicCommitPart? = null
    var receivedGroupAccess: Boolean = false

    override suspend fun writeGroupState(
        access: MlsGroupStateAccess,
        state: MlsSerializedGroupState,
    ): MlsAtomicCommitWriteResult {
        receivedGroupAccess = true
        return write(MlsAtomicCommitPart.GroupState)
    }

    override suspend fun writeCanonicalMessage(
        message: MlsCanonicalMessageRecord,
    ): MlsAtomicCommitWriteResult = write(MlsAtomicCommitPart.CanonicalMessage)

    override suspend fun writeDedupeMarker(
        marker: MlsDedupeMarker,
    ): MlsAtomicCommitWriteResult = write(MlsAtomicCommitPart.DedupeMarker)

    private fun write(part: MlsAtomicCommitPart): MlsAtomicCommitWriteResult {
        if (refusedPart == part) {
            return MlsAtomicCommitWriteResult.Refused(
                if (part == MlsAtomicCommitPart.DedupeMarker) {
                    MlsAtomicCommitWriteRefusal.AlreadyExists
                } else {
                    MlsAtomicCommitWriteRefusal.ConstraintViolation
                },
            )
        }
        log += when (part) {
            MlsAtomicCommitPart.GroupState -> "state"
            MlsAtomicCommitPart.CanonicalMessage -> "message"
            MlsAtomicCommitPart.DedupeMarker -> "dedupe"
        }
        return MlsAtomicCommitWriteResult.Applied
    }
}

private object NoopTransactions : LocalTransactions {
    override suspend fun <R> write(block: suspend () -> R): R = block()
}

private object NoopMlsStorageRecordDao : MlsStorageRecordDao {
    override suspend fun read(ownerId: String, label: String, recordKey: String): MlsStorageRecordEntity? = null
    override suspend fun readList(ownerId: String, label: String, recordKey: String): List<MlsStorageRecordEntity> = emptyList()
    override suspend fun nextItemIndex(ownerId: String, label: String, recordKey: String): Long = 0L
    override suspend fun write(record: MlsStorageRecordEntity) = Unit
    override suspend fun delete(ownerId: String, label: String, recordKey: String) = Unit
    override suspend fun deleteListItem(ownerId: String, label: String, recordKey: String, itemIndex: Long) = Unit
}
