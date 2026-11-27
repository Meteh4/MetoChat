@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.database.dao.MlsCommitJournalDao
import com.metoly.metochat.core.database.entity.MlsCommitJournalEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest

class RoomMlsCommitJournalStoreTest {

    @Test
    fun journalIsOwnerScopedAndCopiesTheEncryptedEventFields() = runTest {
        val dao = RecordingJournalDao()
        val store = RoomMlsCommitJournalStore(dao) { "owner-a" }
        val entry = entry()

        assertEquals(MlsJournalMutation.Applied, store.prepare(entry))
        val row = dao.rows.single()
        assertEquals("owner-a", row.ownerId)
        assertEquals(MlsCommitJournalPhase.PREPARED, row.phase)
        assertTrue(row.groupId.contentEquals(byteArrayOf(0, -1, 3)))
        assertTrue(row.ciphertext.contentEquals(byteArrayOf(7, 8, 9)))
        assertTrue(row.authenticatedData.contentEquals(byteArrayOf(6)))
        assertTrue(row.preStateDigest.contentEquals(digest(1)))
        assertTrue(row.postStateDigest.contentEquals(digest(2)))
    }

    @Test
    fun duplicatePrepareIsIdempotentOnlyForTheSamePayload() = runTest {
        val dao = RecordingJournalDao()
        val store = RoomMlsCommitJournalStore(dao) { "owner-a" }
        val first = entry()

        assertEquals(MlsJournalMutation.Applied, store.prepare(first))
        assertEquals(MlsJournalMutation.AlreadyExists, store.prepare(entry()))
        assertEquals(
            MlsJournalMutation.Conflict,
            store.prepare(entry(conversationId = "different-conversation")),
        )
    }

    @Test
    fun providerPhaseRequiresTheRecordedPostStateDigestAndIsIdempotent() = runTest {
        val dao = RecordingJournalDao()
        val store = RoomMlsCommitJournalStore(dao) { "owner-a" }
        val entry = entry()
        assertEquals(MlsJournalMutation.Applied, store.prepare(entry))

        assertEquals(
            MlsJournalMutation.Conflict,
            store.markProviderApplied(entry.key, digest(9), 20L),
        )
        assertEquals(
            MlsJournalMutation.Applied,
            store.markProviderApplied(entry.key, digest(2), 20L),
        )
        assertEquals(
            MlsJournalMutation.Applied,
            store.markProviderApplied(entry.key, digest(2), 21L),
        )
        assertEquals(MlsCommitJournalPhase.PROVIDER_APPLIED, dao.rows.single().phase)
    }

    @Test
    fun missingOwnerAndJournalReadFailureNeverLookLikeAHealthyEmptyQueue() = runTest {
        val dao = RecordingJournalDao().also { it.failReads = true }
        val store = RoomMlsCommitJournalStore(dao) { null }

        assertEquals(MlsJournalMutation.Unavailable, store.prepare(entry()))
        assertIs<MlsJournalPending.Unavailable>(store.pending())
        assertEquals(MlsJournalMutation.Unavailable, store.delete(entry().key))
        assertIs<MlsJournalPending.Unavailable>(RoomMlsCommitJournalStore(dao) { "owner-a" }.pending())
    }

    @Test
    fun deleteRequiresExactlyOneOwnerScopedMatchingRow() = runTest {
        val dao = RecordingJournalDao()
        val store = RoomMlsCommitJournalStore(dao) { "owner-a" }
        val otherOwner = RoomMlsCommitJournalStore(dao) { "owner-b" }
        val first = entry()
        assertEquals(MlsJournalMutation.Applied, store.prepare(first))
        assertEquals(MlsJournalMutation.Missing, otherOwner.delete(first.key))
        assertEquals(MlsJournalMutation.Missing, store.delete(entry(canonicalId = "other").key))
        assertEquals(1, dao.rows.size)
        assertEquals(MlsJournalMutation.Applied, store.delete(first.key))
        assertTrue(dao.rows.isEmpty())
        assertEquals(MlsJournalMutation.Missing, store.delete(first.key))
    }

    @Test
    fun deleteFailureAndUnexpectedAffectedCountNeverReportApplied() = runTest {
        val dao = RecordingJournalDao()
        val store = RoomMlsCommitJournalStore(dao) { "owner-a" }
        dao.deleteCountOverride = 2
        assertEquals(MlsJournalMutation.Conflict, store.delete(entry().key))
        dao.failDeletes = true
        assertEquals(MlsJournalMutation.Unavailable, store.delete(entry().key))
    }

    @Test
    fun deletePropagatesCancellation() = runTest {
        val dao = RecordingJournalDao().also { it.cancelDeletes = true }
        val store = RoomMlsCommitJournalStore(dao) { "owner-a" }
        assertFailsWith<CancellationException> { store.delete(entry().key) }
    }

    private fun entry(
        canonicalId: String = "canonical-1",
        conversationId: String = "conversation-a",
    ) = MlsCommitJournalEntry(
        key = MlsCommitJournalKey(
            localDeviceId = "device-a",
            groupId = byteArrayOf(0, -1, 3),
            canonicalId = canonicalId,
        ),
        conversationId = conversationId,
        eventKind = "application",
        epoch = 4,
        ciphertext = byteArrayOf(7, 8, 9),
        authenticatedData = byteArrayOf(6),
        contentDigest = ByteArray(32) { 4 },
        preStateDigest = digest(1),
        postStateDigest = digest(2),
        phase = MlsCommitJournalPhase.PREPARED,
        createdAtMillis = 10L,
        updatedAtMillis = 10L,
    )

    private fun digest(value: Int): ByteArray = ByteArray(32) { value.toByte() }
}

private class RecordingJournalDao : MlsCommitJournalDao {
    val rows = mutableListOf<MlsCommitJournalEntity>()
    var failReads: Boolean = false
    var failDeletes: Boolean = false
    var cancelDeletes: Boolean = false
    var deleteCountOverride: Int? = null

    override suspend fun find(
        ownerId: String,
        localDeviceId: String,
        groupId: ByteArray,
        canonicalId: String,
    ): List<MlsCommitJournalEntity> {
        check(!failReads)
        return rows.filter {
            it.ownerId == ownerId &&
                it.localDeviceId == localDeviceId &&
                it.canonicalId == canonicalId &&
                it.groupId.contentEquals(groupId)
        }
    }

    override suspend fun all(ownerId: String): List<MlsCommitJournalEntity> {
        check(!failReads)
        return rows.filter { it.ownerId == ownerId }
    }

    override suspend fun insert(entry: MlsCommitJournalEntity): Long {
        if (rows.any {
                it.ownerId == entry.ownerId &&
                    it.localDeviceId == entry.localDeviceId &&
                    it.canonicalId == entry.canonicalId &&
                    it.groupId.contentEquals(entry.groupId)
            }
        ) return -1L
        rows += entry.copy(
            groupId = entry.groupId.copyOf(),
            ciphertext = entry.ciphertext.copyOf(),
            authenticatedData = entry.authenticatedData.copyOf(),
            contentDigest = entry.contentDigest.copyOf(),
            preStateDigest = entry.preStateDigest.copyOf(),
            postStateDigest = entry.postStateDigest.copyOf(),
        )
        return rows.size.toLong()
    }

    override suspend fun markProviderApplied(
        ownerId: String,
        localDeviceId: String,
        groupId: ByteArray,
        canonicalId: String,
        postStateDigest: ByteArray,
        preparedPhase: String,
        providerAppliedPhase: String,
        updatedAtMillis: Long,
    ): Int {
        val row = rows.firstOrNull {
            it.ownerId == ownerId &&
                it.localDeviceId == localDeviceId &&
                it.canonicalId == canonicalId &&
                it.groupId.contentEquals(groupId) &&
                it.phase == preparedPhase &&
                it.postStateDigest.contentEquals(postStateDigest)
        } ?: return 0
        rows[rows.indexOf(row)] = row.copy(
            phase = providerAppliedPhase,
            updatedAtMillis = updatedAtMillis,
        )
        return 1
    }

    override suspend fun delete(
        ownerId: String,
        localDeviceId: String,
        groupId: ByteArray,
        canonicalId: String,
    ): Int {
        if (cancelDeletes) throw CancellationException("delete cancelled")
        check(!failDeletes)
        deleteCountOverride?.let { return it }
        val before = rows.size
        rows.removeAll {
            it.ownerId == ownerId &&
                it.localDeviceId == localDeviceId &&
                it.canonicalId == canonicalId &&
                it.groupId.contentEquals(groupId)
        }
        return before - rows.size
    }
}
