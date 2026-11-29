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
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.yield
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

    @Test
    fun failedNativeCommitQuarantinesFurtherReceivesInTheSameAdmission() = runTest {
        val journal = RecordingJournalStore()
        val atomic = RecordingRecoveryAtomicCommit()
        val recovery = recovery(journal, atomic)
        val startup = MlsReceiveRecoveryStartup(MlsReceiveRecoveryPort { recovery.recover(it) })
        val provider = RecordingProvider().also {
            it.state = MlsProviderStateRead.Available(byteArrayOf(8, 8), digest(1))
        }
        startup.runAtStartup(provider)
        val native = TestReceiveAdapter().also { it.commitResult = false }
        val path = MlsIncomingReceivePath(startup, atomic.coordinator(journal), recovery, native)

        assertIs<MlsIncomingReceiveResult.Refused>(process(path))
        assertTrue(journal.entry != null)
        assertIs<MlsStartupRecoveryState.Failed>(startup.state.value)
        assertFalse(startup.canAcceptReceives())
        assertEquals(MlsIncomingReceiveResult.RecoveryNotReady, process(path))
        assertEquals(1, native.prepareCalls)
        assertEquals(null, startup.withReadyReceive { "must-not-release" })
        // An empty later read or a reset is not proof the uncertain writer cannot resume.
        journal.entry = null
        startup.reset()
        assertIs<MlsStartupRecoveryState.Failed>(startup.runAtStartup(provider))
    }

    @Test
    fun unknownJournalPrepareOutcomeAlsoQuarantinesAdmission() = runTest {
        val journal = RecordingJournalStore().also { it.prepareResult = MlsJournalMutation.Unavailable }
        val atomic = RecordingRecoveryAtomicCommit()
        val recovery = recovery(journal, atomic)
        val startup = MlsReceiveRecoveryStartup(MlsReceiveRecoveryPort { recovery.recover(it) })
        startup.runAtStartup(RecordingProvider())
        val native = TestReceiveAdapter()
        val path = MlsIncomingReceivePath(startup, atomic.coordinator(journal), recovery, native)

        assertIs<MlsIncomingReceiveResult.Refused>(process(path))
        assertTrue(journal.entry != null, "a reported failure can follow a landed journal write")
        assertEquals(0, native.commitCalls)
        assertEquals(1, native.discardCalls)
        assertIs<MlsStartupRecoveryState.Failed>(startup.state.value)
        assertFalse(startup.canAcceptReceives())
    }

    @Test
    fun successfulJournalCommitAndPreJournalRefusalDoNotQuarantineAdmission() = runTest {
        val journal = RecordingJournalStore()
        val atomic = RecordingRecoveryAtomicCommit()
        val recovery = recovery(journal, atomic)
        val startup = MlsReceiveRecoveryStartup(MlsReceiveRecoveryPort { recovery.recover(it) })
        startup.runAtStartup(RecordingProvider())
        val native = TestReceiveAdapter()
        val path = MlsIncomingReceivePath(startup, atomic.coordinator(journal), recovery, native)

        assertIs<MlsIncomingReceiveResult.Refused>(process(path, expectedEpoch = 5))
        assertTrue(journal.entry == null)
        assertTrue(startup.canAcceptReceives())
        assertEquals(MlsIncomingReceiveResult.Released("released"), process(path))
        assertTrue(journal.entry == null)
        assertTrue(startup.canAcceptReceives())
        assertEquals(listOf("message", "dedupe"), atomic.writes)
    }

    @Test
    fun failedProviderMarkAndAtomicCommitQuarantineAdmission() = runTest {
        for (failure in listOf("mark", "message", "delete", "replay-delete")) {
            val journal = RecordingJournalStore().also {
                if (failure == "mark") it.markResult = MlsJournalMutation.Unavailable
                if (failure.endsWith("delete")) it.deleteResult = MlsJournalMutation.Unavailable
            }
            val atomic = RecordingRecoveryAtomicCommit().also {
                it.refuseMessage = failure == "message"
                it.forceReplay = failure == "replay-delete"
            }
            val recovery = recovery(journal, atomic)
            val startup = MlsReceiveRecoveryStartup(MlsReceiveRecoveryPort { recovery.recover(it) })
            startup.runAtStartup(RecordingProvider())
            val native = TestReceiveAdapter()
            val path = MlsIncomingReceivePath(startup, atomic.coordinator(journal), recovery, native)

            assertIs<MlsIncomingReceiveResult.Refused>(process(path), failure)
            assertTrue(journal.entry != null, failure)
            assertEquals(1, native.commitCalls, failure)
            assertIs<MlsStartupRecoveryState.Failed>(startup.state.value, failure)
            assertEquals(MlsIncomingReceiveResult.RecoveryNotReady, process(path), failure)
            assertEquals(1, native.prepareCalls, failure)
        }
    }

    @Test
    fun missingJournalAtCommitRefusesAndQuarantinesBothWriteAndReplay() = runTest {
        for (replay in listOf(false, true)) {
            val journal = RecordingJournalStore().also { it.vanishOnDelete = true }
            val atomic = RecordingRecoveryAtomicCommit().also { it.forceReplay = replay }
            val recovery = recovery(journal, atomic)
            val startup = MlsReceiveRecoveryStartup(MlsReceiveRecoveryPort { recovery.recover(it) })
            startup.runAtStartup(RecordingProvider())
            val native = TestReceiveAdapter()
            val path = MlsIncomingReceivePath(startup, atomic.coordinator(journal), recovery, native)
            var released = false
            assertIs<MlsIncomingReceiveResult.Refused>(process(path, release = { released = true; "released" }))
            assertFalse(released)
            assertIs<MlsStartupRecoveryState.Failed>(startup.state.value)
            assertEquals(MlsIncomingReceiveResult.RecoveryNotReady, process(path))
            assertEquals(1, native.prepareCalls)
            // A later empty journal cannot prove the first writer's outcome.
            assertIs<MlsStartupRecoveryState.Failed>(startup.runAtStartup(RecordingProvider()))
        }
    }

    @Test
    fun exceptionDuringJournalPrepareQuarantinesButPostCommitReleaseExceptionDoesNot() = runTest {
        val journal = RecordingJournalStore().also { it.throwAfterPrepare = true }
        val atomic = RecordingRecoveryAtomicCommit()
        val recovery = recovery(journal, atomic)
        val startup = MlsReceiveRecoveryStartup(MlsReceiveRecoveryPort { recovery.recover(it) })
        startup.runAtStartup(RecordingProvider())
        val path = MlsIncomingReceivePath(startup, atomic.coordinator(journal), recovery, TestReceiveAdapter())
        assertIs<MlsIncomingReceiveResult.Refused>(process(path))
        assertTrue(journal.entry != null)
        assertIs<MlsStartupRecoveryState.Failed>(startup.state.value)

        val cleanJournal = RecordingJournalStore()
        val cleanAtomic = RecordingRecoveryAtomicCommit()
        val cleanRecovery = recovery(cleanJournal, cleanAtomic)
        val cleanStartup = MlsReceiveRecoveryStartup(MlsReceiveRecoveryPort { cleanRecovery.recover(it) })
        cleanStartup.runAtStartup(RecordingProvider())
        val cleanPath = MlsIncomingReceivePath(cleanStartup, cleanAtomic.coordinator(cleanJournal), cleanRecovery, TestReceiveAdapter())
        assertIs<MlsIncomingReceiveResult.Refused>(process(cleanPath, release = { error("release failed") }))
        assertTrue(cleanJournal.entry == null)
        assertTrue(cleanStartup.canAcceptReceives())
    }

    @Test
    fun acknowledgedReplayDeletesJournalAndKeepsAdmissionReady() = runTest {
        val journal = RecordingJournalStore()
        val atomic = RecordingRecoveryAtomicCommit().also { it.forceReplay = true }
        val recovery = recovery(journal, atomic)
        val startup = MlsReceiveRecoveryStartup(MlsReceiveRecoveryPort { recovery.recover(it) })
        startup.runAtStartup(RecordingProvider())
        val path = MlsIncomingReceivePath(startup, atomic.coordinator(journal), recovery, TestReceiveAdapter())
        var released = false
        assertIs<MlsIncomingReceiveResult.Replayed>(process(path, release = { released = true; "released" }))
        assertFalse(released)
        assertTrue(journal.entry == null)
        assertTrue(startup.canAcceptReceives())
    }

    @Test
    fun validationDiscardMustBeAcknowledgedBeforeAdmissionReopens() = runTest {
        for (aadMismatch in listOf(false, true)) {
            for (mode in listOf("ok", "refused", "exception")) {
                val journal = RecordingJournalStore()
                val atomic = RecordingRecoveryAtomicCommit()
                val recovery = recovery(journal, atomic)
                val startup = MlsReceiveRecoveryStartup(MlsReceiveRecoveryPort { recovery.recover(it) })
                startup.runAtStartup(RecordingProvider())
                val native = TestReceiveAdapter().also {
                    it.discardResult = mode != "refused"
                    if (mode == "exception") it.onDiscard = { error("discard outcome lost") }
                }
                val path = MlsIncomingReceivePath(startup, atomic.coordinator(journal), recovery, native)
                var released = false
                val result = process(
                    path,
                    expectedEpoch = if (aadMismatch) 4 else 5,
                    expectedAuthenticatedData = if (aadMismatch) byteArrayOf(9) else byteArrayOf(6),
                    release = { released = true; "released" },
                )
                assertIs<MlsIncomingReceiveResult.Refused>(result, "$aadMismatch / $mode")
                assertFalse(released)
                assertTrue(journal.entry == null)
                assertEquals(0, native.commitCalls)
                assertTrue(native.lastCandidate!!.plaintext.all { it == 0.toByte() })
                if (mode == "ok") {
                    assertTrue(startup.canAcceptReceives(), "$aadMismatch / $mode")
                } else {
                    assertIs<MlsStartupRecoveryState.Failed>(startup.state.value, "$aadMismatch / $mode")
                    assertEquals(MlsIncomingReceiveResult.RecoveryNotReady, process(path))
                    assertEquals(1, native.prepareCalls)
                }
            }
        }
    }

    @Test
    fun cancellationDuringValidationDiscardQuarantinesBeforeWaitingReceive() = runTest {
        val journal = RecordingJournalStore()
        val atomic = RecordingRecoveryAtomicCommit()
        val recovery = recovery(journal, atomic)
        val startup = MlsReceiveRecoveryStartup(MlsReceiveRecoveryPort { recovery.recover(it) })
        startup.runAtStartup(RecordingProvider())
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val native = TestReceiveAdapter().also {
            it.onDiscard = { entered.complete(Unit); resume.await(); true }
        }
        val path = MlsIncomingReceivePath(startup, atomic.coordinator(journal), recovery, native)
        val first = async { process(path, expectedEpoch = 5) }
        entered.await()
        var released = false
        val second = async { startup.withReadyReceive { released = true; "released" } }
        yield()
        assertFalse(second.isCompleted)
        first.cancelAndJoin()
        assertEquals(null, second.await())
        assertFalse(released)
        assertTrue(journal.entry == null)
        assertIs<MlsStartupRecoveryState.Failed>(startup.state.value)
        assertTrue(native.lastCandidate!!.plaintext.all { it == 0.toByte() })
    }

    @Test
    fun cancellationQuarantinesBeforeAWaitingReceiveCanEnter() = runTest {
        val journal = RecordingJournalStore()
        val atomic = RecordingRecoveryAtomicCommit()
        val recovery = recovery(journal, atomic)
        val startup = MlsReceiveRecoveryStartup(MlsReceiveRecoveryPort { recovery.recover(it) })
        startup.runAtStartup(RecordingProvider())
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val native = TestReceiveAdapter().also {
            it.onCommit = { entered.complete(Unit); resume.await(); true }
        }
        val path = MlsIncomingReceivePath(startup, atomic.coordinator(journal), recovery, native)
        val first = async { process(path) }
        entered.await()
        var released = false
        val second = async { startup.withReadyReceive { released = true; "released" } }
        yield()
        assertFalse(second.isCompleted)
        first.cancelAndJoin()
        assertEquals(null, second.await())
        assertFalse(released)
        assertTrue(journal.entry != null)
        assertIs<MlsStartupRecoveryState.Failed>(startup.state.value)
        assertTrue(native.lastCandidate!!.plaintext.all { it == 0.toByte() })
    }

    private suspend fun process(
        path: MlsIncomingReceivePath,
        expectedEpoch: Long = 4,
        expectedAuthenticatedData: ByteArray = byteArrayOf(6),
        release: suspend (ByteArray) -> String = { "released" },
    ): MlsIncomingReceiveResult<String> =
        path.processNativeApplication(
            localDeviceId = "device-a", groupId = byteArrayOf(1, 2, 3),
            conversationId = "conversation-a", canonicalId = "canonical-1", eventKind = "application",
            serializedMessage = byteArrayOf(7, 8, 9), expectedEpoch = expectedEpoch,
            expectedAuthenticatedData = expectedAuthenticatedData, release = release,
        )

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
    var prepareResult: MlsJournalMutation = MlsJournalMutation.Applied
    var markResult: MlsJournalMutation = MlsJournalMutation.Applied
    var deleteResult: MlsJournalMutation = MlsJournalMutation.Applied
    var throwAfterPrepare = false
    var vanishOnDelete = false

    override suspend fun prepare(entry: MlsCommitJournalEntry): MlsJournalMutation {
        if (this.entry != null) return MlsJournalMutation.AlreadyExists
        this.entry = entry
        if (throwAfterPrepare) error("journal outcome lost")
        return prepareResult
    }

    override suspend fun markProviderApplied(
        key: MlsCommitJournalKey,
        observedPostStateDigest: ByteArray,
        updatedAtMillis: Long,
    ): MlsJournalMutation {
        if (markResult != MlsJournalMutation.Applied) return markResult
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
        if (deleteResult != MlsJournalMutation.Applied) return deleteResult
        if (vanishOnDelete) entry = null
        if (entry == null || !sameKey(entry!!.key, key)) return MlsJournalMutation.Missing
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
    var forceReplay = false
    var refuseMessage = false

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
                if (committed || forceReplay) MlsIncomingDedupeLookup.Existing(request.canonicalMessage)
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
                if (refuseMessage) return MlsAtomicCommitWriteResult.Refused(MlsAtomicCommitWriteRefusal.Unavailable)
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

private class TestReceiveAdapter : MlsNativeReceiveAdapter {
    var prepareCalls = 0
    var commitCalls = 0
    var discardCalls = 0
    var commitResult = true
    var discardResult = true
    var onDiscard: (suspend () -> Boolean)? = null
    var onCommit: (suspend () -> Boolean)? = null
    var lastCandidate: MlsNativeReceiveCandidate? = null

    override suspend fun prepare(localDeviceId: String, groupId: ByteArray, serializedMessage: ByteArray): MlsNativeReceiveCandidate {
        prepareCalls++
        return MlsNativeReceiveCandidate(
            operationId = "native-1", plaintext = byteArrayOf(1, 2), authenticatedData = byteArrayOf(6),
            epoch = 4, serializedGroupState = byteArrayOf(1, 2), preStateDigest = ByteArray(32) { 1 },
            postStateDigest = ByteArray(32) { 2 }, contentDigest = ByteArray(32) { 4 },
        ).also { lastCandidate = it }
    }

    override suspend fun commit(operationId: String): Boolean {
        commitCalls++
        return onCommit?.invoke() ?: commitResult
    }

    override suspend fun discard(operationId: String): Boolean {
        discardCalls++
        return onDiscard?.invoke() ?: discardResult
    }
}
