@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.database.LocalTransactions
import com.metoly.metochat.core.database.dao.MlsStorageRecordDao
import com.metoly.metochat.core.database.entity.MlsStorageRecordEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield

/**
 * P03-025a: the OpenMLS-shaped six primitives are opaque at the Room boundary and authenticated
 * before serialized values are released to a future adapter.
 */
class MlsStoragePrimitivesTest {

    @Test
    fun storageAddressEncodingIsBinarySafeAndCanonical() {
        assertEquals("00ff106162", canonicalMlsStorageComponent(byteArrayOf(0, -1, 16, 0x61, 0x62)))
        assertNotEquals(
            canonicalMlsStorageComponent("a".encodeToByteArray()),
            canonicalMlsStorageComponent("a".encodeToByteArray() + byteArrayOf(0)),
            "different serialized key bytes must not share a Room address",
        )
    }

    @Test
    fun writeAndReadRoundTripOnlyStoresAProtectedEnvelope() = runTest {
        val dao = FakeMlsStorageRecordDao()
        val transactions = PrimitiveRecordingTransactions()
        val primitive = primitive(dao, transactions)
        val plaintext = "serialized group state".encodeToByteArray()

        assertEquals(MlsStorageMutation.Applied, primitive.write(LABEL, KEY, plaintext))
        assertEquals(1, transactions.writes)
        assertEquals(1, transactions.checkpoints)
        assertEquals(1, dao.rows.size)
        assertEquals(canonicalMlsStorageComponent(LABEL), dao.rows.single().label)
        assertEquals(canonicalMlsStorageComponent(KEY), dao.rows.single().recordKey)
        assertEquals(MLS_STORAGE_SCHEMA_GENERATION, dao.rows.single().schemaGeneration)
        assertTrue(
            dao.rows.single().ciphertext.toList().windowed(plaintext.size).none { it == plaintext.toList() },
            "the Room row contains the OpenMLS plaintext instead of a protected envelope",
        )

        val opened = assertIs<MlsStorageRead.Value>(primitive.read(LABEL, KEY))
        assertEquals(plaintext.toList(), opened.bytes.toList())
    }

    @Test
    fun appendReadListAndDeleteListPreserveOrderAndRemoveOnlyTheMatchingItem() = runTest {
        val dao = FakeMlsStorageRecordDao()
        val primitive = primitive(dao)
        val first = "first".encodeToByteArray()
        val second = "second".encodeToByteArray()
        val third = "third".encodeToByteArray()

        assertEquals(MlsStorageMutation.Applied, primitive.append(LABEL, KEY, first))
        assertEquals(MlsStorageMutation.Applied, primitive.append(LABEL, KEY, second))
        assertEquals(MlsStorageMutation.Applied, primitive.append(LABEL, KEY, third))
        assertEquals(
            listOf(first.toList(), second.toList(), third.toList()),
            assertIs<MlsStorageListRead.Values>(primitive.readList(LABEL, KEY)).bytes.map { it.toList() },
        )

        assertEquals(MlsStorageMutation.Applied, primitive.deleteList(LABEL, KEY, second))
        assertEquals(2, dao.rows.size, "deleteList must remove the protected row, not only hide it from reads")
        assertEquals(
            listOf(0L, 2L),
            dao.rows.map { it.itemIndex }.sorted(),
        )
        assertEquals(
            listOf(first.toList(), third.toList()),
            assertIs<MlsStorageListRead.Values>(primitive.readList(LABEL, KEY)).bytes.map { it.toList() },
        )
        assertEquals(MlsStorageMutation.Applied, primitive.delete(LABEL, KEY))
        assertTrue(dao.rows.isEmpty(), "delete must hard-delete every protected row for the logical key")
        assertEquals(MlsStorageListRead.Empty, primitive.readList(LABEL, KEY))
    }

    @Test
    fun writeReplacesAnyPreviousAppendList() = runTest {
        val dao = FakeMlsStorageRecordDao()
        val primitive = primitive(dao)
        primitive.append(LABEL, KEY, "old-1".encodeToByteArray())
        primitive.append(LABEL, KEY, "old-2".encodeToByteArray())

        assertEquals(MlsStorageMutation.Applied, primitive.write(LABEL, KEY, "new".encodeToByteArray()))

        assertEquals(1, dao.rows.size)
        assertEquals(
            "new",
            assertIs<MlsStorageRead.Value>(primitive.read(LABEL, KEY)).bytes.decodeToString(),
        )
    }

    @Test
    fun absentOrLockedVaultRefusesBeforeTheDaoCanChange() = runTest {
        val absentVault = InMemorySecretVault()
        val absentDao = FakeMlsStorageRecordDao()
        val absentTransactions = PrimitiveRecordingTransactions()
        val absentPrimitive = primitive(absentDao, absentTransactions, vault = absentVault)

        assertEquals(
            MlsStorageMutation.Refused(MlsStorageRefusal.NoMasterKey),
            absentPrimitive.write(LABEL, KEY, byteArrayOf(1, 2, 3)),
        )
        assertTrue(absentDao.rows.isEmpty())
        assertEquals(0, absentTransactions.writes)

        val lockedVault = provisionedVault().also { it.locked = true }
        val lockedDao = FakeMlsStorageRecordDao()
        val lockedTransactions = PrimitiveRecordingTransactions()
        val lockedPrimitive = primitive(lockedDao, lockedTransactions, vault = lockedVault)

        assertEquals(
            MlsStorageMutation.Refused(MlsStorageRefusal.Vault(VaultState.Locked)),
            lockedPrimitive.append(LABEL, KEY, byteArrayOf(4, 5, 6)),
        )
        assertTrue(lockedDao.rows.isEmpty())
        assertEquals(0, lockedTransactions.writes)
    }

    @Test
    fun ownerNamespaceAndSchemaGenerationAreFailClosed() = runTest {
        val dao = FakeMlsStorageRecordDao()
        val primitive = primitive(dao, owner = "owner-a")
        primitive.write(LABEL, KEY, "secret".encodeToByteArray())

        assertEquals(MlsStorageRead.Missing, primitive(dao, owner = "owner-b").read(LABEL, KEY))

        dao.rows[0] = dao.rows[0].copy(schemaGeneration = 99)
        assertEquals(
            MlsStorageRead.Refused(MlsStorageRefusal.UnknownSchemaGeneration(99)),
            primitive.read(LABEL, KEY),
        )
    }

    @Test
    fun preCanonicalAddressGenerationIsRefused() = runTest {
        val dao = FakeMlsStorageRecordDao()
        val primitive = primitive(dao)
        primitive.write(LABEL, KEY, "secret".encodeToByteArray())
        dao.rows[0] = dao.rows[0].copy(schemaGeneration = MLS_STORAGE_SCHEMA_GENERATION - 1)

        assertEquals(
            MlsStorageRead.Refused(MlsStorageRefusal.UnknownSchemaGeneration(MLS_STORAGE_SCHEMA_GENERATION - 1)),
            primitive.read(LABEL, KEY),
        )
    }

    @Test
    fun tamperingRefusesTheWholeListAndDoesNotDeleteAnItem() = runTest {
        val dao = FakeMlsStorageRecordDao()
        val primitive = primitive(dao)
        primitive.append(LABEL, KEY, "safe".encodeToByteArray())
        primitive.append(LABEL, KEY, "target".encodeToByteArray())
        dao.rows[0].ciphertext[dao.rows[0].ciphertext.lastIndex] =
            (dao.rows[0].ciphertext.last().toInt() xor 1).toByte()

        assertEquals(
            MlsStorageListRead.Refused(MlsStorageRefusal.NotAuthenticated),
            primitive.readList(LABEL, KEY),
        )
        assertEquals(
            MlsStorageMutation.Refused(MlsStorageRefusal.NotAuthenticated),
            primitive.deleteList(LABEL, KEY, "target".encodeToByteArray()),
        )
        assertEquals(2, dao.rows.size, "a failed authentication must not turn into a delete")
    }

    @Test
    fun groupStateIsBoundToAuthenticatedOwnerDeviceAndOpaqueGroupId() = runTest {
        val dao = FakeMlsStorageRecordDao()
        val ownerPrimitive = primitive(dao, owner = "owner-a")
        val ownerStorage = MlsGroupStateStorage(ownerPrimitive)
        val groupId = byteArrayOf(0, -1, 0x2a)
        val serializedState = byteArrayOf(9, 8, 7, 0)

        assertEquals(
            MlsStorageMutation.Applied,
            ownerStorage.write("device-a", groupId, serializedState),
        )
        assertTrue(
            assertIs<MlsStorageRead.Value>(ownerStorage.read("device-a", groupId)).bytes.contentEquals(serializedState),
        )
        assertEquals(
            MlsStorageRead.Missing,
            ownerStorage.read("device-b", groupId),
            "a second local device must not open the first device's group state",
        )
        assertEquals(
            MlsStorageRead.Missing,
            MlsGroupStateStorage(primitive(dao, owner = "owner-b")).read("device-a", groupId),
            "a second account must not open the first account's group state",
        )
        assertEquals(
            MlsStorageRead.Missing,
            ownerStorage.read("device-a", byteArrayOf(0, -1, 0x2b)),
            "a different opaque GroupId must address a different record",
        )

        assertEquals(MlsStorageMutation.Applied, ownerStorage.delete("device-a", groupId))
        assertTrue(dao.rows.isEmpty(), "group-state deletion must remove the protected row")
    }

    @Test
    fun groupStateAddressIsLengthFramedAndRejectsUnboundedInput() {
        val left = MlsGroupStateAddress.key("ab", byteArrayOf('c'.code.toByte()))
        val right = MlsGroupStateAddress.key("a", "bc".encodeToByteArray())
        assertNotEquals(left?.toList(), right?.toList())
        assertEquals(null, MlsGroupStateAddress.key("", byteArrayOf(1)))
        assertEquals(null, MlsGroupStateAddress.key("device", byteArrayOf()))
        assertEquals(null, MlsGroupStateAddress.key("device", ByteArray(256)))
    }

    @Test
    fun invalidGroupStateAddressFailsBeforeStorageMutation() = runTest {
        val dao = FakeMlsStorageRecordDao()
        val storage = MlsGroupStateStorage(primitive(dao))

        assertEquals(
            MlsStorageMutation.Refused(MlsStorageRefusal.InvalidAddress),
            storage.write("", byteArrayOf(1), byteArrayOf(2)),
        )
        assertEquals(
            MlsStorageRead.Refused(MlsStorageRefusal.InvalidAddress),
            storage.read("device", byteArrayOf()),
        )
        assertTrue(dao.rows.isEmpty())
    }

    @Test
    fun exclusiveGroupOperationSerializesConcurrentWorkerSnapshots() = runTest {
        // Separate facade instances model separate app workers; the default serializer is process-shared.
        val firstWorker = MlsGroupStateStorage(primitive(FakeMlsStorageRecordDao()))
        val secondWorker = MlsGroupStateStorage(primitive(FakeMlsStorageRecordDao()))
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val secondEntered = CompletableDeferred<Unit>()
        var active = 0
        var maximumActive = 0

        val first = async {
            firstWorker.withExclusiveOperation("device-a", byteArrayOf(1, 2, 3)) {
                active++
                maximumActive = maxOf(maximumActive, active)
                firstEntered.complete(Unit)
                releaseFirst.await()
                active--
                MlsStorageMutation.Applied
            }
        }
        firstEntered.await()
        val second = async {
            secondWorker.withExclusiveOperation("device-a", byteArrayOf(1, 2, 3)) {
                secondEntered.complete(Unit)
                active++
                maximumActive = maxOf(maximumActive, active)
                active--
                MlsStorageMutation.Applied
            }
        }
        yield()

        assertFalse(secondEntered.isCompleted, "a second worker must wait for the same group snapshot")
        assertEquals(1, maximumActive)
        releaseFirst.complete(Unit)
        assertIs<MlsGroupOperationResult.Completed<MlsStorageMutation>>(first.await())
        assertIs<MlsGroupOperationResult.Completed<MlsStorageMutation>>(second.await())
        assertTrue(secondEntered.isCompleted)
    }

    @Test
    fun batchRefusalRollsBackEarlierMutations() = runTest {
        val dao = FakeMlsStorageRecordDao()
        val transactions = SnapshotTransactions(dao)
        val primitive = primitive(dao, transactions)
        val listKey = "list".encodeToByteArray()
        val extraKey = "extra".encodeToByteArray()
        primitive.write(LABEL, KEY, "original".encodeToByteArray())
        primitive.append(LABEL, listKey, "target".encodeToByteArray())
        val listRow = dao.rows.single { it.recordKey == canonicalMlsStorageComponent(listKey) }
        listRow.ciphertext[listRow.ciphertext.lastIndex] = (listRow.ciphertext.last().toInt() xor 1).toByte()
        val before = dao.snapshotForComparison()
        val previousCheckpoints = transactions.checkpoints

        val result = primitive.applyBatch(
            listOf(
                MlsStorageBatchMutation(MlsStorageBatchKind.Delete, LABEL, KEY, byteArrayOf()),
                MlsStorageBatchMutation(MlsStorageBatchKind.Append, LABEL, extraKey, byteArrayOf(7)),
                MlsStorageBatchMutation(MlsStorageBatchKind.DeleteItem, LABEL, listKey, "target".encodeToByteArray()),
            ),
        )

        assertEquals(MlsStorageMutation.Refused(MlsStorageRefusal.NotAuthenticated), result)
        assertEquals(before, dao.snapshotForComparison(), "all earlier batch mutations must roll back")
        assertEquals(1, transactions.rollbacks)
        assertEquals(previousCheckpoints, transactions.checkpoints, "refusal must not report a committed deletion")
    }

    @Test
    fun successfulBatchPreservesMutationOrderAndCheckpointsReplacement() = runTest {
        val dao = FakeMlsStorageRecordDao()
        val transactions = SnapshotTransactions(dao)
        val primitive = primitive(dao, transactions)
        primitive.append(LABEL, KEY, "old".encodeToByteArray())
        val beforeWrites = transactions.writes
        val beforeCheckpoints = transactions.checkpoints
        assertEquals(
            MlsStorageMutation.Applied,
            primitive.applyBatch(
                listOf(
                    MlsStorageBatchMutation(MlsStorageBatchKind.Write, LABEL, KEY, "new".encodeToByteArray()),
                    MlsStorageBatchMutation(MlsStorageBatchKind.Append, LABEL, KEY, "second".encodeToByteArray()),
                    MlsStorageBatchMutation(MlsStorageBatchKind.DeleteItem, LABEL, KEY, "new".encodeToByteArray()),
                ),
            ),
        )
        assertEquals(listOf("second"), assertIs<MlsStorageListRead.Values>(primitive.readList(LABEL, KEY)).bytes.map {
            it.decodeToString()
        })
        assertEquals(beforeWrites + 1, transactions.writes)
        assertEquals(beforeCheckpoints + 1, transactions.checkpoints)
    }

    @Test
    fun batchCancellationRollsBackAndPropagates() = runTest {
        val dao = FakeMlsStorageRecordDao()
        val transactions = SnapshotTransactions(dao)
        val primitive = primitive(dao, transactions)
        primitive.write(LABEL, KEY, "original".encodeToByteArray())
        val before = dao.snapshotForComparison()
        dao.readListFailure = CancellationException("injected cancellation")

        assertFailsWith<CancellationException> {
            primitive.applyBatch(
                listOf(
                    MlsStorageBatchMutation(MlsStorageBatchKind.Delete, LABEL, KEY, byteArrayOf()),
                    MlsStorageBatchMutation(MlsStorageBatchKind.DeleteItem, LABEL, KEY, byteArrayOf(1)),
                ),
            )
        }
        assertEquals(before, dao.snapshotForComparison())
        assertEquals(1, transactions.rollbacks)
    }

    @Test
    fun batchSealRefusalHappensBeforeTheTransaction() = runTest {
        val dao = FakeMlsStorageRecordDao()
        val transactions = SnapshotTransactions(dao)
        val vault = provisionedVault()
        val primitive = primitive(dao, transactions, vault = vault)
        primitive.write(LABEL, KEY, "original".encodeToByteArray())
        val before = dao.snapshotForComparison()
        val previousWrites = transactions.writes
        vault.locked = true
        assertEquals(
            MlsStorageMutation.Refused(MlsStorageRefusal.Vault(VaultState.Locked)),
            primitive.applyBatch(
                listOf(
                    MlsStorageBatchMutation(MlsStorageBatchKind.Delete, LABEL, KEY, byteArrayOf()),
                    MlsStorageBatchMutation(MlsStorageBatchKind.Write, LABEL, KEY, byteArrayOf(3)),
                ),
            ),
        )
        assertEquals(before, dao.snapshotForComparison())
        assertEquals(previousWrites, transactions.writes)
    }

    @Test
    fun batchDaoExceptionRollsBackAndPropagates() = runTest {
        val dao = FakeMlsStorageRecordDao()
        val transactions = SnapshotTransactions(dao)
        val primitive = primitive(dao, transactions)
        primitive.write(LABEL, KEY, "original".encodeToByteArray())
        val before = dao.snapshotForComparison()
        dao.failAfterWrite = true
        assertFailsWith<IllegalStateException> {
            primitive.applyBatch(listOf(MlsStorageBatchMutation(MlsStorageBatchKind.Write, LABEL, KEY, byteArrayOf(9))))
        }
        assertEquals(before, dao.snapshotForComparison())
        assertEquals(1, transactions.rollbacks)
    }

    @Test
    fun batchCheckpointFailureIsNotReportedAsRollback() = runTest {
        val dao = FakeMlsStorageRecordDao()
        val transactions = SnapshotTransactions(dao)
        val primitive = primitive(dao, transactions)
        transactions.failCheckpoint = true
        assertFailsWith<IllegalStateException> {
            primitive.applyBatch(listOf(MlsStorageBatchMutation(MlsStorageBatchKind.Write, LABEL, KEY, byteArrayOf(9))))
        }
        assertEquals(listOf(9.toByte()), assertIs<MlsStorageRead.Value>(primitive.read(LABEL, KEY)).bytes.toList())
        assertEquals(0, transactions.rollbacks)
    }

    private suspend fun primitive(
        dao: FakeMlsStorageRecordDao,
        transactions: LocalTransactions = PrimitiveRecordingTransactions(),
        owner: String = OWNER,
        vault: InMemorySecretVault? = null,
    ): MlsStoragePrimitives {
        val actualVault = vault ?: provisionedVault()
        return MlsStoragePrimitives(
            records = ProtectedRecordStore(vault = actualVault, crypto = com.metoly.metochat.core.crypto.CryptoPlatform()),
            dao = dao,
            transactions = transactions,
            ownerId = { owner },
        )
    }

    private suspend fun provisionedVault(): InMemorySecretVault = InMemorySecretVault().also { vault ->
        check(vault.write(RECORD_MASTER_KEY_NAME, SecretMaterial(ByteArray(32) { 7 })) == ProtectedSecretWrite.Stored)
    }

    private companion object {
        const val OWNER = "owner-a"
        val LABEL = "GroupState".encodeToByteArray()
        val KEY = "group-1".encodeToByteArray()
    }
}

private class PrimitiveRecordingTransactions : LocalTransactions {

    var writes: Int = 0
    var checkpoints: Int = 0

    override suspend fun <R> write(block: suspend () -> R): R {
        writes++
        return block()
    }

    override suspend fun checkpointAfterProtectedDelete() {
        checkpoints++
    }
}

/** Fake transaction semantics only; real Room rollback and crash behavior require platform tests. */
private class SnapshotTransactions(private val dao: FakeMlsStorageRecordDao) : LocalTransactions {
    var writes = 0
    var rollbacks = 0
    var checkpoints = 0
    var failCheckpoint = false

    override suspend fun <R> write(block: suspend () -> R): R {
        writes++
        val snapshot = dao.rows.map { it.copy(ciphertext = it.ciphertext.copyOf()) }
        return try {
            block()
        } catch (failure: Throwable) {
            dao.rows.clear()
            dao.rows.addAll(snapshot)
            rollbacks++
            throw failure
        }
    }

    override suspend fun checkpointAfterProtectedDelete() {
        checkpoints++
        check(!failCheckpoint)
    }
}

private class FakeMlsStorageRecordDao : MlsStorageRecordDao {

    val rows = mutableListOf<MlsStorageRecordEntity>()
    var readListFailure: Throwable? = null
    var failAfterWrite: Boolean = false

    fun snapshotForComparison(): List<List<Any>> = rows.map {
        listOf(it.ownerId, it.label, it.recordKey, it.itemIndex, it.schemaGeneration, it.ciphertext.toList())
    }

    override suspend fun read(ownerId: String, label: String, recordKey: String): MlsStorageRecordEntity? =
        rows.firstOrNull { it.ownerId == ownerId && it.label == label && it.recordKey == recordKey && it.itemIndex == 0L }

    override suspend fun readList(ownerId: String, label: String, recordKey: String): List<MlsStorageRecordEntity> {
        readListFailure?.let { throw it }
        return rows.filter { it.ownerId == ownerId && it.label == label && it.recordKey == recordKey }
            .sortedBy { it.itemIndex }
    }

    override suspend fun nextItemIndex(ownerId: String, label: String, recordKey: String): Long =
        (rows.filter { it.ownerId == ownerId && it.label == label && it.recordKey == recordKey }
            .maxOfOrNull { it.itemIndex } ?: -1L) + 1L

    override suspend fun write(record: MlsStorageRecordEntity) {
        rows.removeAll {
            it.ownerId == record.ownerId && it.label == record.label &&
                it.recordKey == record.recordKey && it.itemIndex == record.itemIndex
        }
        rows += record
        check(!failAfterWrite)
    }

    override suspend fun delete(ownerId: String, label: String, recordKey: String) {
        rows.removeAll { it.ownerId == ownerId && it.label == label && it.recordKey == recordKey }
    }

    override suspend fun deleteListItem(ownerId: String, label: String, recordKey: String, itemIndex: Long) {
        rows.removeAll {
            it.ownerId == ownerId && it.label == label && it.recordKey == recordKey && it.itemIndex == itemIndex
        }
    }
}
