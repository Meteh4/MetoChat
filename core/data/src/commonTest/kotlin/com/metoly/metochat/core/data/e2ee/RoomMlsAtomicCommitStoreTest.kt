@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.database.dao.MlsDedupeMarkerDao
import com.metoly.metochat.core.database.dao.MlsIncomingEventDao
import com.metoly.metochat.core.database.entity.MlsDedupeMarkerEntity
import com.metoly.metochat.core.database.entity.MlsIncomingEventEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class RoomMlsAtomicCommitStoreTest {

    @Test
    fun canonicalEventAndDedupeMarkerUseTheAuthenticatedOwnerAndBinaryGroupId() = runTest {
        val events = RecordingIncomingEventDao()
        val markers = RecordingDedupeMarkerDao()
        val store = RoomMlsAtomicCommitStore(events, markers) { "owner-a" }
        val groupId = byteArrayOf(0, -1, 16)
        val message = message(groupId)
        val marker = marker(groupId)

        assertEquals(MlsAtomicCommitWriteResult.Applied, store.writeCanonicalMessage(message))
        assertEquals(MlsAtomicCommitWriteResult.Applied, store.writeDedupeMarker(marker))
        assertEquals("owner-a", events.rows.single().ownerId)
        assertTrue(events.rows.single().groupId.contentEquals(groupId))
        assertTrue(events.rows.single().ciphertext.contentEquals(byteArrayOf(7, 8, 9)))
        assertTrue(events.rows.single().authenticatedData.contentEquals(byteArrayOf(6)))
        assertEquals("owner-a", markers.rows.single().ownerId)
        assertTrue(markers.rows.single().groupId.contentEquals(groupId))
        assertTrue(markers.rows.single().contentDigest.contentEquals(ByteArray(32) { 1 }))
    }

    @Test
    fun duplicateCanonicalEventOrMarkerReturnsTypedAlreadyExists() = runTest {
        val events = RecordingIncomingEventDao()
        val markers = RecordingDedupeMarkerDao()
        val store = RoomMlsAtomicCommitStore(events, markers) { "owner-a" }
        val groupId = byteArrayOf(1, 2, 3)

        assertEquals(MlsAtomicCommitWriteResult.Applied, store.writeCanonicalMessage(message(groupId)))
        assertEquals(
            MlsAtomicCommitWriteResult.Refused(MlsAtomicCommitWriteRefusal.AlreadyExists),
            store.writeCanonicalMessage(message(groupId)),
        )
        assertEquals(MlsAtomicCommitWriteResult.Applied, store.writeDedupeMarker(marker(groupId)))
        assertEquals(
            MlsAtomicCommitWriteResult.Refused(MlsAtomicCommitWriteRefusal.AlreadyExists),
            store.writeDedupeMarker(marker(groupId)),
        )
    }

    @Test
    fun lookupDistinguishesMissingExistingAndConflictingCanonicalMarkers() = runTest {
        val events = RecordingIncomingEventDao()
        val markers = RecordingDedupeMarkerDao()
        val store = RoomMlsAtomicCommitStore(events, markers) { "owner-a" }
        val groupId = byteArrayOf(1, 2, 3)
        val request = request(groupId)

        assertIs<MlsIncomingDedupeLookup.Missing>(store.lookupDedupe(request))

        store.writeCanonicalMessage(message(groupId))
        store.writeDedupeMarker(marker(groupId))
        val existing = assertIs<MlsIncomingDedupeLookup.Existing>(store.lookupDedupe(request))
        assertEquals("canonical-1", existing.canonicalMessage.canonicalId)
        assertTrue(existing.canonicalMessage.copyGroupId().contentEquals(groupId))
        assertTrue(existing.canonicalMessage.copyCiphertext().contentEquals(byteArrayOf(7, 8, 9)))

        assertEquals(
            MlsIncomingDedupeLookup.Refused(MlsAtomicCommitWriteRefusal.ConstraintViolation),
            store.lookupDedupe(request(groupId, digest = ByteArray(32) { 2 })),
        )
        assertIs<MlsIncomingDedupeLookup.Missing>(store.lookupDedupe(request(byteArrayOf(9, 8, 7))))
        assertIs<MlsIncomingDedupeLookup.Missing>(
            RoomMlsAtomicCommitStore(events, markers) { "owner-b" }.lookupDedupe(request(groupId)),
        )
    }

    @Test
    fun missingAuthenticatedOwnerRefusesBeforeEitherCanonicalTableChanges() = runTest {
        val events = RecordingIncomingEventDao()
        val markers = RecordingDedupeMarkerDao()
        val store = RoomMlsAtomicCommitStore(events, markers) { null }

        assertEquals(
            MlsAtomicCommitWriteResult.Refused(MlsAtomicCommitWriteRefusal.Unavailable),
            store.writeCanonicalMessage(message(byteArrayOf(1))),
        )
        assertEquals(
            MlsAtomicCommitWriteResult.Refused(MlsAtomicCommitWriteRefusal.Unavailable),
            store.writeDedupeMarker(marker(byteArrayOf(1))),
        )
        assertTrue(events.rows.isEmpty())
        assertTrue(markers.rows.isEmpty())
    }

    @Test
    fun groupStateWriterUsesTheExistingTransactionPath() = runTest {
        val transactions = CountingTransactions()
        val storage = MlsGroupStateStorage(
            primitives = MlsStoragePrimitives(
                records = ProtectedRecordStore(InMemorySecretVault().also {
                    assertEquals(
                        ProtectedSecretWrite.Stored,
                        it.write(RECORD_MASTER_KEY_NAME, SecretMaterial(ByteArray(32) { 7 })),
                    )
                }, com.metoly.metochat.core.crypto.CryptoPlatform()),
                dao = RecordingStorageDao(),
                transactions = transactions,
                ownerId = { "owner-a" },
            ),
        )
        val store = RoomMlsAtomicCommitStore(
            RecordingIncomingEventDao(),
            RecordingDedupeMarkerDao(),
        ) { "owner-a" }

        val outcome = transactions.write {
            val admitted = storage.withExclusiveOperation("device-a", byteArrayOf(1, 2, 3)) {
                store.writeGroupState(this, MlsSerializedGroupState(byteArrayOf(4, 5, 6)))
            }
            assertIs<MlsGroupOperationResult.Completed<MlsAtomicCommitWriteResult>>(admitted).value
        }

        assertEquals(MlsAtomicCommitWriteResult.Applied, outcome)
        assertEquals(1, transactions.writes, "the group-state writer must not open a nested transaction")
    }

    private fun message(groupId: ByteArray) = MlsCanonicalMessageRecord(
        conversationId = "conversation-a",
        canonicalId = "canonical-1",
        eventKind = "application",
        epoch = 4,
        groupId = groupId,
        ciphertext = byteArrayOf(7, 8, 9),
        authenticatedData = byteArrayOf(6),
    )

    private fun marker(groupId: ByteArray, digest: ByteArray = ByteArray(32) { 1 }) = MlsDedupeMarker(
        canonicalId = "canonical-1",
        groupId = groupId,
        digest = digest,
    )

    private fun request(
        groupId: ByteArray,
        digest: ByteArray = ByteArray(32) { 1 },
    ) = MlsAtomicCommitRequest(
        localDeviceId = "device-a",
        groupId = groupId,
        serializedGroupState = MlsSerializedGroupState(byteArrayOf(5, 4, 3)),
        canonicalMessage = message(groupId),
        dedupeMarker = marker(groupId, digest),
    )
}

private class RecordingIncomingEventDao : MlsIncomingEventDao {
    val rows = mutableListOf<MlsIncomingEventEntity>()

    override suspend fun count(ownerId: String, groupId: ByteArray, canonicalId: String): Long =
        rows.count { it.ownerId == ownerId && it.canonicalId == canonicalId && it.groupId.contentEquals(groupId) }
            .toLong()

    override suspend fun find(ownerId: String, groupId: ByteArray, canonicalId: String): MlsIncomingEventEntity? =
        rows.firstOrNull { it.ownerId == ownerId && it.canonicalId == canonicalId && it.groupId.contentEquals(groupId) }

    override suspend fun insert(event: MlsIncomingEventEntity): Long {
        if (exists(event.ownerId, event.groupId, event.canonicalId)) return -1L
        rows += event.copy(
            groupId = event.groupId.copyOf(),
            ciphertext = event.ciphertext.copyOf(),
            authenticatedData = event.authenticatedData.copyOf(),
        )
        return rows.size.toLong()
    }
}

private class RecordingDedupeMarkerDao : MlsDedupeMarkerDao {
    val rows = mutableListOf<MlsDedupeMarkerEntity>()

    override suspend fun count(ownerId: String, groupId: ByteArray, canonicalId: String): Long =
        rows.count { it.ownerId == ownerId && it.canonicalId == canonicalId && it.groupId.contentEquals(groupId) }
            .toLong()

    override suspend fun find(ownerId: String, groupId: ByteArray, canonicalId: String): MlsDedupeMarkerEntity? =
        rows.firstOrNull { it.ownerId == ownerId && it.canonicalId == canonicalId && it.groupId.contentEquals(groupId) }

    override suspend fun insert(marker: MlsDedupeMarkerEntity): Long {
        if (exists(marker.ownerId, marker.groupId, marker.canonicalId)) return -1L
        rows += marker.copy(groupId = marker.groupId.copyOf(), contentDigest = marker.contentDigest.copyOf())
        return rows.size.toLong()
    }
}

private class CountingTransactions : com.metoly.metochat.core.database.LocalTransactions {
    var writes = 0

    override suspend fun <R> write(block: suspend () -> R): R {
        writes++
        return block()
    }
}

private class RecordingStorageDao : com.metoly.metochat.core.database.dao.MlsStorageRecordDao {
    private val rows = mutableListOf<com.metoly.metochat.core.database.entity.MlsStorageRecordEntity>()

    override suspend fun read(ownerId: String, label: String, recordKey: String) =
        rows.firstOrNull { it.ownerId == ownerId && it.label == label && it.recordKey == recordKey && it.itemIndex == 0L }

    override suspend fun readList(ownerId: String, label: String, recordKey: String) =
        rows.filter { it.ownerId == ownerId && it.label == label && it.recordKey == recordKey }

    override suspend fun nextItemIndex(ownerId: String, label: String, recordKey: String): Long = 0L

    override suspend fun write(record: com.metoly.metochat.core.database.entity.MlsStorageRecordEntity) {
        rows += record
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
