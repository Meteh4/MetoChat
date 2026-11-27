@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.database.LocalTransactions
import com.metoly.metochat.core.database.dao.MlsStorageRecordDao
import com.metoly.metochat.core.database.entity.MlsStorageRecordEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest

class MlsCommitJournalTest {

    @Test
    fun journalAndApplyPersistsBeforeCallingTheProviderAndCommitsAfterItsDigest() = runTest {
        val journal = RecordingJournalStore()
        val atomic = RecordingRecoveryAtomicCommit()
        val recovery = recovery(journal, atomic)
        val providerCalls = mutableListOf<String>()
        val request = request()

        val result = recovery.journalAndApply(
            request = request,
            preStateDigest = digest(1),
            postStateDigest = digest(2),
        ) {
            providerCalls += "provider"
            assertTrue(journal.entry != null, "the provider must run only after Prepared is durable")
            MlsProviderApplyResult.Applied(digest(2))
        }

        val completed = assertIs<MlsJournaledReceiveResult.Completed>(result)
        assertIs<MlsAtomicCommitResult.Applied>(completed.result)
        assertEquals(listOf("provider"), providerCalls)
        assertEquals(listOf("message", "dedupe"), atomic.writes)
        assertTrue(journal.entry == null)
    }

    @Test
    fun preparedJournalWithThePreStateRemainsBlockedAcrossRecoveryRuns() = runTest {
        val journal = RecordingJournalStore()
        val provider = RecordingProvider()
        val atomic = RecordingRecoveryAtomicCommit()
        val recovery = recovery(journal, atomic)
        val pre = digest(1)
        val post = digest(2)

        assertEquals(
            MlsJournalMutation.Applied,
            recovery.prepareReceive(request(), pre, post),
        )
        provider.state = MlsProviderStateRead.Available(byteArrayOf(8, 8), pre)

        val result = assertIs<MlsRecoveryRun.Completed>(recovery.recover(provider))
        val blocked = assertIs<MlsRecoveryOutcome.Blocked>(result.outcomes.single())
        assertIs<MlsRecoveryBlockReason.ProviderPreStateUnproven>(blocked.reason)
        assertTrue(journal.entry != null, "the observed pre-state cannot prove no writer is in flight")
        assertTrue(atomic.writes.isEmpty())

        val secondStart = assertIs<MlsRecoveryRun.Completed>(recovery(journal, atomic).recover(provider))
        assertIs<MlsRecoveryBlockReason.ProviderPreStateUnproven>(
            assertIs<MlsRecoveryOutcome.Blocked>(secondStart.outcomes.single()).reason,
        )
        assertTrue(journal.entry != null)
        assertTrue(atomic.writes.isEmpty())
    }

    @Test
    fun anUnprovenPreStateKeepsStartupReceiveAdmissionClosed() = runTest {
        val journal = RecordingJournalStore()
        val recovery = recovery(journal, RecordingRecoveryAtomicCommit())
        assertEquals(MlsJournalMutation.Applied, recovery.prepareReceive(request(), digest(1), digest(2)))
        val provider = RecordingProvider().also {
            it.state = MlsProviderStateRead.Available(byteArrayOf(8, 8), digest(1))
        }
        val startup = MlsReceiveRecoveryStartup(MlsReceiveRecoveryPort { recovery.recover(it) })

        val blocked = assertIs<MlsStartupRecoveryState.Blocked>(startup.runAtStartup(provider))
        assertEquals(listOf(MlsRecoveryBlockReason.ProviderPreStateUnproven), blocked.reasons)
        assertFalse(startup.canAcceptReceives())
        var released = false
        assertEquals(null, startup.withReadyReceive { released = true; "released" })
        assertFalse(released)
        assertTrue(journal.entry != null)
    }

    @Test
    fun recoveryDoesNotEraseJournalWhileAnotherProviderCallIsInFlight() = runTest {
        val journal = RecordingJournalStore()
        val atomic = RecordingRecoveryAtomicCommit()
        val writer = recovery(journal, atomic)
        val provider = RecordingProvider().also {
            it.state = MlsProviderStateRead.Available(byteArrayOf(8, 8), digest(1))
        }
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val inFlight = async {
            writer.journalAndApply(request(), digest(1), digest(2)) {
                entered.complete(Unit)
                resume.await()
                MlsProviderApplyResult.Applied(digest(2))
            }
        }
        entered.await()

        try {
            val run = assertIs<MlsRecoveryRun.Completed>(recovery(journal, atomic).recover(provider))
            assertIs<MlsRecoveryBlockReason.ProviderPreStateUnproven>(
                assertIs<MlsRecoveryOutcome.Blocked>(run.outcomes.single()).reason,
            )
            assertTrue(journal.entry != null, "the writer must still own its durable journal")
            assertTrue(atomic.writes.isEmpty())
        } finally {
            resume.complete(Unit)
        }
        assertIs<MlsJournaledReceiveResult.Completed>(inFlight.await())
        assertTrue(journal.entry == null)
        assertEquals(listOf("message", "dedupe"), atomic.writes)
    }

    @Test
    fun preparedJournalWithPostStateStaysBlockedAcrossRecoveryAndStartup() = runTest {
        val journal = RecordingJournalStore()
        val atomic = RecordingRecoveryAtomicCommit()
        val recovery = recovery(journal, atomic)
        assertEquals(MlsJournalMutation.Applied, recovery.prepareReceive(request(), digest(1), digest(2)))
        val provider = RecordingProvider().also {
            it.state = MlsProviderStateRead.Available(byteArrayOf(9, 9), digest(2))
        }

        repeat(2) {
            val run = assertIs<MlsRecoveryRun.Completed>(recovery.recover(provider))
            assertIs<MlsRecoveryBlockReason.ProviderPostStateUnproven>(
                assertIs<MlsRecoveryOutcome.Blocked>(run.outcomes.single()).reason,
            )
            assertTrue(journal.entry != null)
            assertTrue(atomic.writes.isEmpty())
        }
        val startup = MlsReceiveRecoveryStartup(MlsReceiveRecoveryPort { recovery.recover(it) })
        val blocked = assertIs<MlsStartupRecoveryState.Blocked>(startup.runAtStartup(provider))
        assertEquals(listOf(MlsRecoveryBlockReason.ProviderPostStateUnproven), blocked.reasons)
        assertFalse(startup.canAcceptReceives())
        assertEquals(null, startup.withReadyReceive { "released" })
        assertTrue(journal.entry != null)
        assertTrue(atomic.writes.isEmpty())
    }

    @Test
    fun postStateRecoveryDoesNotStealJournalFromAnInFlightWriter() = runTest {
        val journal = RecordingJournalStore()
        val atomic = RecordingRecoveryAtomicCommit()
        val writer = recovery(journal, atomic)
        val provider = RecordingProvider()
        val providerApplied = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val inFlight = async {
            writer.journalAndApply(request(), digest(1), digest(2)) {
                // The host wrote the final fence, but the callback has not returned yet.
                provider.state = MlsProviderStateRead.Available(byteArrayOf(9, 9), digest(2))
                providerApplied.complete(Unit)
                resume.await()
                MlsProviderApplyResult.Applied(digest(2))
            }
        }
        providerApplied.await()
        try {
            val run = assertIs<MlsRecoveryRun.Completed>(recovery(journal, atomic).recover(provider))
            assertIs<MlsRecoveryBlockReason.ProviderPostStateUnproven>(
                assertIs<MlsRecoveryOutcome.Blocked>(run.outcomes.single()).reason,
            )
            assertTrue(journal.entry != null, "recovery must not delete an active writer's journal")
            assertTrue(atomic.writes.isEmpty())
        } finally {
            resume.complete(Unit)
        }
        assertIs<MlsJournaledReceiveResult.Completed>(inFlight.await())
        assertTrue(journal.entry == null)
        assertEquals(listOf("message", "dedupe"), atomic.writes)
    }

    @Test
    fun preStateAfterProviderAppliedRemainsBlockedWithItsDistinctReason() = runTest {
        val journal = RecordingJournalStore()
        val atomic = RecordingRecoveryAtomicCommit()
        val recovery = recovery(journal, atomic)
        val request = request()
        assertEquals(MlsJournalMutation.Applied, recovery.prepareReceive(request, digest(1), digest(2)))
        assertEquals(MlsJournalMutation.Applied, recovery.providerApplied(requestKey(request), digest(2)))
        val provider = RecordingProvider().also {
            it.state = MlsProviderStateRead.Available(byteArrayOf(8, 8), digest(1))
        }

        val run = assertIs<MlsRecoveryRun.Completed>(recovery.recover(provider))
        assertIs<MlsRecoveryBlockReason.ProviderRolledBackAfterApply>(
            assertIs<MlsRecoveryOutcome.Blocked>(run.outcomes.single()).reason,
        )
        assertTrue(journal.entry != null)
        assertTrue(atomic.writes.isEmpty())
    }

    @Test
    fun providerAppliedJournalWithPostStateAlsoStaysBlocked() = runTest {
        val journal = RecordingJournalStore()
        val atomic = RecordingRecoveryAtomicCommit()
        val recovery = recovery(journal, atomic)
        val request = request()
        assertEquals(MlsJournalMutation.Applied, recovery.prepareReceive(request, digest(1), digest(2)))
        assertEquals(MlsJournalMutation.Applied, recovery.providerApplied(requestKey(request), digest(2)))
        val provider = RecordingProvider().also {
            it.state = MlsProviderStateRead.Available(byteArrayOf(9, 9), digest(2))
        }

        val run = assertIs<MlsRecoveryRun.Completed>(recovery.recover(provider))
        assertIs<MlsRecoveryBlockReason.ProviderPostStateUnproven>(
            assertIs<MlsRecoveryOutcome.Blocked>(run.outcomes.single()).reason,
        )
        assertTrue(journal.entry != null)
        assertTrue(atomic.writes.isEmpty())
    }

    @Test
    fun aDivergentProviderStateBlocksAndRetainsTheJournalForInvestigation() = runTest {
        val journal = RecordingJournalStore()
        val provider = RecordingProvider()
        val atomic = RecordingRecoveryAtomicCommit()
        val recovery = recovery(journal, atomic)
        val pre = digest(1)
        val post = digest(2)
        val divergent = digest(3)

        assertEquals(MlsJournalMutation.Applied, recovery.prepareReceive(request(), pre, post))
        provider.state = MlsProviderStateRead.Available(byteArrayOf(7, 7), divergent)

        val result = assertIs<MlsRecoveryRun.Completed>(recovery.recover(provider))
        val blocked = assertIs<MlsRecoveryOutcome.Blocked>(result.outcomes.single())
        assertIs<MlsRecoveryBlockReason.ProviderStateDiverged>(blocked.reason)
        assertTrue(journal.entry != null)
        assertTrue(atomic.writes.isEmpty())
    }

    @Test
    fun providerAppliedPhaseCannotBeRecordedWithAStalePostStateDigest() = runTest {
        val journal = RecordingJournalStore()
        val recovery = recovery(journal, RecordingRecoveryAtomicCommit())
        val pre = digest(1)
        val post = digest(2)
        val stale = digest(3)
        val request = request()

        assertEquals(MlsJournalMutation.Applied, recovery.prepareReceive(request, pre, post))
        assertEquals(
            MlsJournalMutation.Conflict,
            recovery.providerApplied(requestKey(request), stale),
        )
        assertEquals(MlsCommitJournalPhase.PREPARED, journal.entry?.phase)
    }

    @Test
    fun journalReadFailureIsNotReportedAsAnEmptyRecoveryQueue() = runTest {
        val journal = RecordingJournalStore().also { it.readUnavailable = true }
        val recovery = recovery(journal, RecordingRecoveryAtomicCommit())

        assertIs<MlsRecoveryRun.JournalUnavailable>(recovery.recover(RecordingProvider()))
    }

    private fun recovery(
        journal: RecordingJournalStore,
        atomic: RecordingRecoveryAtomicCommit,
    ): MlsCrashRecoveryCoordinator = MlsCrashRecoveryCoordinator(
        journal = journal,
        atomicCommit = atomic.coordinator(journal),
        nowMillis = { 100L },
    )

    private fun request(): MlsAtomicCommitRequest {
        val groupId = byteArrayOf(1, 2, 3)
        return MlsAtomicCommitRequest(
            localDeviceId = "device-a",
            groupId = groupId,
            serializedGroupState = MlsSerializedGroupState(byteArrayOf(5, 4, 3)),
            canonicalMessage = MlsCanonicalMessageRecord(
                conversationId = "conversation-a",
                canonicalId = "canonical-1",
                eventKind = "application",
                epoch = 4,
                groupId = groupId,
                ciphertext = byteArrayOf(7, 8, 9),
                authenticatedData = byteArrayOf(6),
            ),
            dedupeMarker = MlsDedupeMarker(
                canonicalId = "canonical-1",
                groupId = groupId,
                digest = ByteArray(32) { 4 },
            ),
        )
    }

    private fun requestKey(request: MlsAtomicCommitRequest) = MlsCommitJournalKey(
        localDeviceId = request.localDeviceId,
        groupId = request.copyGroupId(),
        canonicalId = request.canonicalMessage.canonicalId,
    )

    private fun digest(value: Int): ByteArray = ByteArray(32) { value.toByte() }

}

private class RecordingJournalStore : MlsCommitJournalStore {
    var entry: MlsCommitJournalEntry? = null
    var readUnavailable: Boolean = false

    override suspend fun prepare(entry: MlsCommitJournalEntry): MlsJournalMutation {
        if (this.entry != null) return MlsJournalMutation.AlreadyExists
        this.entry = entry
        return MlsJournalMutation.Applied
    }

    override suspend fun markProviderApplied(
        key: MlsCommitJournalKey,
        observedPostStateDigest: ByteArray,
        updatedAtMillis: Long,
    ): MlsJournalMutation {
        val current = entry ?: return MlsJournalMutation.Missing
        if (!sameKey(current.key, key)) return MlsJournalMutation.Missing
        if (current.phase != MlsCommitJournalPhase.PREPARED ||
            !current.copyPostStateDigest().contentEquals(observedPostStateDigest)
        ) {
            return MlsJournalMutation.Conflict
        }
        entry = current.withPhase(MlsCommitJournalPhase.PROVIDER_APPLIED, updatedAtMillis)
        return MlsJournalMutation.Applied
    }

    override suspend fun pending(): MlsJournalPending =
        if (readUnavailable) MlsJournalPending.Unavailable
        else MlsJournalPending.Available(listOfNotNull(entry))

    override suspend fun delete(key: MlsCommitJournalKey): MlsJournalMutation {
        if (entry == null || !sameKey(entry!!.key, key)) return MlsJournalMutation.Applied
        entry = null
        return MlsJournalMutation.Applied
    }

    private fun sameKey(first: MlsCommitJournalKey, second: MlsCommitJournalKey): Boolean =
        first.localDeviceId == second.localDeviceId &&
            first.canonicalId == second.canonicalId &&
            first.copyGroupId().contentEquals(second.copyGroupId())

    private fun MlsCommitJournalEntry.withPhase(phase: String, updatedAtMillis: Long) = MlsCommitJournalEntry(
        key = key,
        conversationId = conversationId,
        eventKind = eventKind,
        epoch = epoch,
        ciphertext = copyCiphertext(),
        authenticatedData = copyAuthenticatedData(),
        contentDigest = copyContentDigest(),
        preStateDigest = copyPreStateDigest(),
        postStateDigest = copyPostStateDigest(),
        phase = phase,
        createdAtMillis = createdAtMillis,
        updatedAtMillis = updatedAtMillis,
    )
}

private class RecordingProvider : MlsProviderStateReader {
    var state: MlsProviderStateRead = MlsProviderStateRead.Unavailable

    override suspend fun read(localDeviceId: String, groupId: ByteArray): MlsProviderStateRead = state

    override suspend fun checkAvailability(): MlsProviderStateAvailability = MlsProviderStateAvailability.Available
}

private class RecordingRecoveryAtomicCommit {
    val writes = mutableListOf<String>()
    val transactions = RecoveryTransactions()
    private var committed = false

    fun coordinator(journal: MlsCommitJournalStore): MlsAtomicCommitCoordinator = MlsAtomicCommitCoordinator(
        groupState = MlsGroupStateStorage(
            MlsStoragePrimitives(
                records = ProtectedRecordStore(
                    vault = InMemorySecretVault(),
                    crypto = CryptoPlatform(),
                ),
                dao = EmptyStorageDao,
                transactions = transactions,
                ownerId = { "owner-a" },
            ),
        ),
        transactions = transactions,
        store = object : MlsAtomicCommitStore {
            override suspend fun lookupDedupe(request: MlsAtomicCommitRequest): MlsIncomingDedupeLookup =
                if (committed) MlsIncomingDedupeLookup.Existing(request.canonicalMessage)
                else MlsIncomingDedupeLookup.Missing

            override suspend fun writeGroupState(
                access: MlsGroupStateAccess,
                state: MlsSerializedGroupState,
            ): MlsAtomicCommitWriteResult {
                writes += "state"
                return MlsAtomicCommitWriteResult.Applied
            }

            override suspend fun writeCanonicalMessage(
                message: MlsCanonicalMessageRecord,
            ): MlsAtomicCommitWriteResult {
                writes += "message"
                return MlsAtomicCommitWriteResult.Applied
            }

            override suspend fun writeDedupeMarker(
                marker: MlsDedupeMarker,
            ): MlsAtomicCommitWriteResult {
                writes += "dedupe"
                committed = true
                return MlsAtomicCommitWriteResult.Applied
            }
        },
        journal = journal,
    )
}

private class RecoveryTransactions : LocalTransactions {
    var writesCount: Int = 0
    val writes: Int get() = writesCount

    override suspend fun <R> write(block: suspend () -> R): R {
        writesCount++
        return block()
    }
}

private object EmptyStorageDao : MlsStorageRecordDao {
    override suspend fun read(ownerId: String, label: String, recordKey: String): MlsStorageRecordEntity? = null

    override suspend fun readList(ownerId: String, label: String, recordKey: String): List<MlsStorageRecordEntity> = emptyList()

    override suspend fun nextItemIndex(ownerId: String, label: String, recordKey: String): Long = 0L

    override suspend fun write(record: MlsStorageRecordEntity) = Unit

    override suspend fun delete(ownerId: String, label: String, recordKey: String) = Unit

    override suspend fun deleteListItem(ownerId: String, label: String, recordKey: String, itemIndex: Long) = Unit
}
