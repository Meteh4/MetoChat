@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.data.device.DeviceDirectoryEntry
import com.metoly.metochat.core.data.device.DeviceKeyHistoryEntry
import com.metoly.metochat.core.data.device.DeviceBindingFormat
import com.metoly.metochat.core.data.device.DeviceBindingPayload
import com.metoly.metochat.core.data.device.DeviceKeyRecord
import com.metoly.metochat.core.data.device.DeviceLifecycle
import com.metoly.metochat.core.data.device.KeyHistoryRepository
import com.metoly.metochat.core.data.device.KeyHistoryStorage
import com.metoly.metochat.core.data.device.MlsConversationDeviceEntry
import com.metoly.metochat.core.data.device.MlsDeviceDirectorySource
import com.metoly.metochat.core.data.device.MlsGroupCommitEvent
import com.metoly.metochat.core.data.device.MlsGroupCommitReceipt
import com.metoly.metochat.core.data.device.MlsGroupStateEchoEntry
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.model.user.LocalDeviceInfo
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

/**
 * P03-103's second witness: what the group-commit catch-up does when the page it is served cannot move
 * it forward.
 *
 * The guarantee under test is the refusal, not the absence of a crash. [MlsDeviceLifecycleCoordinator]
 * derives its read position from the native epoch it already holds (P03-051 refused to store one), and the
 * loop that walks the event log may only read an *empty* page as "caught up". A page of rows at or below
 * the held epoch means the cursor cannot advance, and the next round would re-read the same page forever —
 * so the round has to end as a refusal. A silent `return true` there is how an unsyncable member looks
 * healthy: it never joins the new epoch, never decrypts, and reports no failure.
 *
 * These cases deliberately pin more than the boolean. The refusal is also what a failed join produces
 * (both `return false`), so the assertions include the cursors the pager was asked for and how many times
 * the epoch was read: those distinguish "the loop advanced, then refused to spin" from "the loop never
 * got anywhere", which the return value alone cannot.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MlsDeviceLifecycleCoordinatorCatchUpTest {

    private val groupIdText = Base64.Default.encode("group-under-test".encodeToByteArray())
    private val conversationId = "conv-1"
    private val accountId = "0b9c1a2d-3e4f-4a5b-8c6d-7e8f90a1b2c3"
    private val myDeviceId = "3f2b9c1e-4d5a-4f6b-8c7d-90e1f2a3b4c5"
    private val senderAccountId = "9a8b7c6d-5e4f-4a3b-8c1d-2e3f4a5b6c7d"
    private val senderDeviceId = "8a7b6c5d-4e3f-4a2b-9c1d-0e1f2a3b4c5d"
    private val nativeAppliedOutcome = MlsNativeGroupCommitOutcome.Applied(
        MlsNativeGroupLifecycle(
            kind = MlsNativeGroupLifecycle.Kind.Joined,
            epoch = 6L,
            operationId = "",
            commit = ByteArray(0),
            commitHash = ByteArray(0),
            welcomes = emptyList(),
            senderBinding = DeviceBindingFormat.encode(
                DeviceBindingPayload(
                    accountId = senderAccountId,
                    deviceId = senderDeviceId,
                    keyVersion = 1,
                    ciphersuite = DeviceBindingFormat.SUPPORTED_CIPHERSUITES.single(),
                    signingKeyFingerprint = "a".repeat(64),
                ),
            ),
            committedLeafSet = byteArrayOf(1),
        ),
    )

    // ---------------------------------------------------------------------------------------------
    // The witness
    // ---------------------------------------------------------------------------------------------

    @Test
    fun rejectedCommitMovesOnlyTheSequenceCursorAndStillReportsCatchUpFailure() = runTest {
        val rejected = commitEvent(sequence = 1L, epoch = 6L, claimedPriorEpoch = 5L)
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            nativeOutcomes = listOf(MlsNativeGroupCommitOutcome.Rejected),
        ) { afterEpoch, afterSequence ->
            if (afterEpoch == 5L && afterSequence == 0L) listOf(rejected) else emptyList()
        }

        assertFalse(
            h.coordinator.synchronizeAcceptedEvents(conversationId),
            "a rejected candidate must not be reported as caught up",
        )
        assertEquals(listOf(5L to 0L, 5L to 1L), h.directory.requestedCursors)
        assertEquals(5L, h.native.currentEpoch)
        assertEquals(1, h.native.commitAttempts)
        assertEquals(0, h.native.groupCommitAttempts, "ordinary catch-up must never initiate recovery")
        assertEquals(null, h.directory.lastAcceptedReceipt)
    }

    @Test
    fun aUserConfirmedRecoveryPublishesOnlyAnOpenMlsRejectedCandidateAsSuperseded() = runTest {
        val rejected = commitEvent(sequence = 7L, epoch = 6L, claimedPriorEpoch = 5L)
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            nativeOutcomes = listOf(MlsNativeGroupCommitOutcome.Rejected),
        ) { afterEpoch, afterSequence ->
            if (afterEpoch == 5L && afterSequence < rejected.commitSeq) listOf(rejected) else emptyList()
        }

        assertEquals(
            MlsRejectedCommitRecoveryResult.Recovered,
            h.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId),
        )
        val receipt = assertNotNull(h.directory.lastAcceptedReceipt)
        assertEquals(7L, h.directory.acceptedSupersedesSeq)
        assertEquals(8L, receipt.commitSeq)
        assertEquals(7L, receipt.supersedesSeq)
        assertEquals(5L, receipt.claimedPriorEpoch)
        assertEquals(6L, receipt.epoch)
        assertEquals("", h.directory.selfUpdateWelcome)
        assertEquals(emptyList(), h.directory.selfUpdateKeyPackages)
        assertEquals(6L, h.native.currentEpoch)
        assertEquals(1, h.native.groupCommitAttempts)
    }

    @Test
    fun recoveryRefusesIfTheRejectedEventWasSupersededBeforeSubmission() = runTest {
        val rejected = commitEvent(sequence = 1L, epoch = 6L, claimedPriorEpoch = 5L)
        var initialRead = true
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            nativeOutcomes = listOf(MlsNativeGroupCommitOutcome.Rejected),
        ) { _, afterSequence ->
            if (afterSequence > 0L) {
                emptyList()
            } else if (initialRead) {
                initialRead = false
                listOf(rejected)
            } else {
                listOf(rejected.copy(supersededBySeq = 2L))
            }
        }

        assertEquals(
            MlsRejectedCommitRecoveryResult.Refused,
            h.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId),
        )
        assertEquals(null, h.directory.lastAcceptedReceipt)
        assertEquals(0, h.native.groupCommitAttempts)
        assertEquals(5L, h.native.currentEpoch)
    }

    @Test
    fun confirmedRecoveryWithNoRejectedCandidateDoesNotCreateOrSubmitACommit() = runTest {
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
        ) { _, _ -> emptyList() }

        assertEquals(
            MlsRejectedCommitRecoveryResult.NoRejectedCommit,
            h.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId),
        )
        assertEquals(null, h.directory.lastAcceptedReceipt)
        assertEquals(0, h.native.groupCommitAttempts)
    }

    @Test
    fun anOrderedReplacementCanApplyFromTheUnchangedEpochAfterARejectedCandidate() = runTest {
        val rejected = commitEvent(sequence = 1L, epoch = 6L, claimedPriorEpoch = 5L)
        val replacement = commitEvent(
            sequence = 2L,
            epoch = 6L,
            claimedPriorEpoch = 5L,
            supersedesSeq = rejected.commitSeq,
        )
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            nativeOutcomes = listOf(
                MlsNativeGroupCommitOutcome.Rejected,
                nativeAppliedOutcome,
            ),
        ) { afterEpoch, afterSequence ->
            listOf(rejected, replacement).filter {
                it.claimedPriorEpoch >= afterEpoch && it.commitSeq > afterSequence
            }
        }

        assertTrue(h.coordinator.synchronizeAcceptedEvents(conversationId))
        assertEquals(listOf(5L to 0L, 6L to 2L), h.directory.requestedCursors)
        assertEquals(6L, h.native.currentEpoch)
        assertEquals(2, h.native.commitAttempts)
    }

    /**
     * P04-013 item 5: even when native reports an applied Commit, the coordinator re-checks the
     * authenticated committer against the DS event. A result bound to another device is refused,
     * so a mis-attributed Commit can never be reported as applied.
     */
    @Test
    fun anAppliedCommitAttributedToAnotherDeviceIsRefused() = runTest {
        val event = commitEvent(sequence = 1L, epoch = 6L, claimedPriorEpoch = 5L)
        val impostor = MlsNativeGroupCommitOutcome.Applied(
            MlsNativeGroupLifecycle(
                kind = MlsNativeGroupLifecycle.Kind.Joined,
                epoch = 6L,
                operationId = "",
                commit = ByteArray(0),
                commitHash = ByteArray(0),
                welcomes = emptyList(),
                senderBinding = DeviceBindingFormat.encode(
                    DeviceBindingPayload(
                        accountId = senderAccountId,
                        deviceId = "5f5f5f5f-5f5f-4f5f-8f5f-5f5f5f5f5f5f",
                        keyVersion = 1,
                        ciphersuite = DeviceBindingFormat.SUPPORTED_CIPHERSUITES.single(),
                        signingKeyFingerprint = "b".repeat(64),
                    ),
                ),
                committedLeafSet = byteArrayOf(1),
            ),
        )
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            nativeOutcomes = listOf(impostor),
        ) { afterEpoch, afterSequence ->
            listOf(event).filter { it.claimedPriorEpoch >= afterEpoch && it.commitSeq > afterSequence }
        }

        assertFalse(
            h.coordinator.synchronizeAcceptedEvents(conversationId),
            "a Commit whose authenticated sender is not the DS-named sender must not count as applied",
        )
        assertEquals(listOf(5L to 0L), h.directory.requestedCursors, "catch-up stops at the mis-attributed event")
        assertEquals(0, h.directory.echoReads, "no echo comparison runs for a refused apply")
    }

    @Test
    fun authenticatedSameEpochPeerDivergenceMakesCatchUpFailClosedAfterTheApply() = runTest {
        val event = commitEvent(sequence = 1L, epoch = 6L, claimedPriorEpoch = 5L)
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            nativeOutcomes = listOf(nativeAppliedOutcome),
            signsEchoes = true,
        ) { afterEpoch, afterSequence ->
            listOf(event).filter { it.claimedPriorEpoch >= afterEpoch && it.commitSeq > afterSequence }
        }
        h.trustPeerAndServeEcho(authenticatorByte = 0x07)

        assertFalse(
            h.coordinator.synchronizeAcceptedEvents(conversationId),
            "authenticated same-epoch divergence must stop catch-up",
        )
        assertEquals(6L, h.native.currentEpoch, "the native apply itself is not undone")
        assertEquals(listOf(5L to 0L), h.directory.requestedCursors, "no later page is read after a fork signal")
        assertEquals(1, h.directory.echoReads)
    }

    @Test
    fun aDetectedForkIsRecordedAndStillBlocksAfterRestartWithoutReadingTheDs() = runTest {
        val event = commitEvent(sequence = 1L, epoch = 6L, claimedPriorEpoch = 5L)
        val store = InMemoryMlsForkSuspicionStore()
        val first = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            nativeOutcomes = listOf(nativeAppliedOutcome),
            signsEchoes = true,
            forkSuspicions = store,
        ) { afterEpoch, afterSequence ->
            listOf(event).filter { it.claimedPriorEpoch >= afterEpoch && it.commitSeq > afterSequence }
        }
        first.trustPeerAndServeEcho(authenticatorByte = 0x07)
        assertFalse(first.coordinator.synchronizeAcceptedEvents(conversationId))

        val recorded = assertIs<MlsForkSuspicionRead.Suspected>(store.read(myDeviceId, conversationId))
        assertEquals(6L, recorded.suspicion.epoch)
        assertEquals(setOf(senderAccountId to senderDeviceId), recorded.suspicion.divergentPeerDevices)

        val restarted = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(6L),
            forkSuspicions = store,
        ) { _, _ -> emptyList() }

        assertFalse(restarted.coordinator.synchronizeAcceptedEvents(conversationId))
        assertEquals(emptyList(), restarted.directory.requestedCursors, "a recorded fork stops before any DS read")
        assertEquals(
            MlsRejectedCommitRecoveryResult.Refused,
            restarted.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId),
            "rejected-commit recovery must not publish into a suspected fork",
        )
        assertEquals(0, restarted.native.groupCommitAttempts)
    }

    @Test
    fun anUnreadableForkRecordBlocksCatchUpRatherThanReadingAsClear() = runTest {
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            forkSuspicions = UnreadableForkSuspicionStore,
        ) { _, _ -> emptyList() }

        assertFalse(h.coordinator.synchronizeAcceptedEvents(conversationId))
        assertEquals(emptyList(), h.directory.requestedCursors)
        assertEquals(MlsForkHold.Unreadable, h.coordinator.forkHold(conversationId))
    }

    @Test
    fun aForkInAnotherConversationDoesNotBlockThisOne() = runTest {
        val store = InMemoryMlsForkSuspicionStore()
        store.record(myDeviceId, MlsForkSuspicion("conv-other", 3L, setOf(senderAccountId to senderDeviceId)))
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            forkSuspicions = store,
        ) { _, _ -> emptyList() }

        assertTrue(h.coordinator.synchronizeAcceptedEvents(conversationId))
        assertEquals(listOf(5L to 0L), h.directory.requestedCursors)
        assertEquals(MlsForkHold.None, h.coordinator.forkHold(conversationId))
        assertEquals(MlsForkHold.Suspected, h.coordinator.forkHold("conv-other"))
    }

    @Test
    fun agreeingPeerEchoDoesNotBlockCatchUp() = runTest {
        assertCatchUpProceeds(UnconfinedTestDispatcher(testScheduler), served = true)
    }

    @Test
    fun missingPeerEchoIsIncompleteEvidenceAndDoesNotBlockCatchUp() = runTest {
        assertCatchUpProceeds(UnconfinedTestDispatcher(testScheduler), served = false)
    }

    private suspend fun assertCatchUpProceeds(dispatcher: CoroutineDispatcher, served: Boolean) {
        val event = commitEvent(sequence = 1L, epoch = 6L, claimedPriorEpoch = 5L)
        val h = harness(
            dispatcher = dispatcher,
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            nativeOutcomes = listOf(nativeAppliedOutcome),
            signsEchoes = true,
        ) { afterEpoch, afterSequence ->
            listOf(event).filter { it.claimedPriorEpoch >= afterEpoch && it.commitSeq > afterSequence }
        }
        h.trustPeerAndServeEcho(authenticatorByte = 0x06, served = served)

        assertTrue(h.coordinator.synchronizeAcceptedEvents(conversationId))
        assertEquals(6L, h.native.currentEpoch)
        assertEquals(1, h.directory.echoReads)
    }

    @Test
    fun supersededWelcomeIsSkippedBeforeCommitOrWelcomeDecoding() = runTest {
        val superseded = commitEvent(
            sequence = 1L,
            epoch = 1L,
            claimedPriorEpoch = 0L,
            supersededBySeq = 2L,
        ).copy(
            commit = "not-base64!",
            welcome = "not-base64!",
            recipientDeviceIds = listOf(myDeviceId),
        )
        val h = harness(dispatcher = UnconfinedTestDispatcher(testScheduler)) { _, _ -> emptyList() }

        assertTrue(h.coordinator.joinAcceptedEvent(conversationId, superseded))
        assertEquals(0, h.native.joinAttempts)
        assertEquals(0, h.native.commitAttempts)
    }

    @Test
    fun supersededStagedWelcomeReceiptIsDiscardedBeforeCatchUpRetries() = runTest {
        val superseded = commitEvent(
            sequence = 1L,
            epoch = 1L,
            claimedPriorEpoch = 0L,
            supersedesSeq = null,
            supersededBySeq = 2L,
        ).copy(recipientDeviceIds = listOf(myDeviceId))
        val replacement = commitEvent(
            sequence = 2L,
            epoch = 1L,
            claimedPriorEpoch = 0L,
            supersedesSeq = 1L,
        )
        val staged = MlsWelcomeAcknowledgement(
            conversationId = conversationId,
            receiptId = superseded.receiptId,
            groupId = superseded.groupId,
            epoch = superseded.epoch,
            commitHash = superseded.commitHash,
            deviceId = myDeviceId,
        )
        val acknowledgements = FakeAcknowledgementQueue(listOf(staged))
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            acknowledgements = acknowledgements,
        ) { _, afterSequence ->
            listOf(superseded, replacement).filter { it.commitSeq > afterSequence }
        }

        assertTrue(h.coordinator.synchronizeAcceptedEvents(conversationId))
        assertTrue(acknowledgements.entries.isEmpty())
        assertEquals(0, h.native.joinAttempts)
        assertEquals(0, h.native.commitAttempts)
    }

    @Test
    fun aPageWithNoTargetedWelcomeCanAdvanceAcrossSequencePages() = runTest {
        // With no local group, an event whose Welcome belongs to another device is skipped without
        // treating its sender-claimed epoch as an epoch transition for this installation.
        val all = listOf(
            commitEvent(sequence = 1L, epoch = 1L, claimedPriorEpoch = 0L),
            commitEvent(sequence = 2L, epoch = 2L, claimedPriorEpoch = 1L),
        )
        val h = harness(dispatcher = UnconfinedTestDispatcher(testScheduler)) { afterEpoch, afterSequence ->
            all.filter {
                it.claimedPriorEpoch >= afterEpoch && it.commitSeq > afterSequence
            }.take(1)
        }

        assertTrue(h.coordinator.synchronizeAcceptedEvents(conversationId))
        assertEquals(listOf(0L to 0L, 0L to 1L, 0L to 2L), h.directory.requestedCursors)
        assertEquals(0, h.native.commitAttempts)
    }

    @Test
    fun theCatchUpStartsAtTheHeldEpochWithASeparateZeroSequenceCursor() = runTest {
        val held = 5L
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(held),
        ) { _, _ -> emptyList() }

        assertTrue(h.coordinator.synchronizeAcceptedEvents(conversationId))
        assertEquals(listOf(held to 0L), h.directory.requestedCursors)
    }

    @Test
    fun probeSnapshotReportsOnlyAFixedCodeWhenTheNativeGroupIsMissing() = runTest {
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Missing,
        ) { _, _ -> emptyList() }

        assertEquals(
            MlsSelfUpdateProbeResult.Refused("native_group_missing"),
            h.coordinator.inspectSnapshot(conversationId),
        )
    }

    @Test
    fun selfUpdateUsesWelcomelessDsReceiptAndAdvancesCadenceOnlyAfterNativeCommit() = runTest {
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
        ) { _, _ -> emptyList() }

        val before = assertNotNull(h.coordinator.snapshot(conversationId))
        assertEquals(5L, before.epoch)
        assertEquals(0L, before.acceptedUpdateCount)
        assertEquals(64, before.epochAuthenticatorFingerprint.length)

        val after = assertNotNull(h.coordinator.performSelfUpdate(conversationId))
        assertEquals("", h.directory.selfUpdateWelcome)
        assertEquals(emptyList(), h.directory.selfUpdateKeyPackages)
        assertEquals(6L, h.directory.lastAcceptedReceipt?.epoch)
        assertEquals(6L, after.epoch)
        assertEquals(1L, after.acceptedUpdateCount)
        assertTrue(before.epochAuthenticatorFingerprint != after.epochAuthenticatorFingerprint)
        assertEquals(1, h.native.groupCommitAttempts)
    }

    // ---------------------------------------------------------------------------------------------
    // Fakes
    // ---------------------------------------------------------------------------------------------

    private fun commitEvent(
        sequence: Long,
        epoch: Long,
        claimedPriorEpoch: Long,
        supersedesSeq: Long? = null,
        supersededBySeq: Long? = null,
    ) = MlsGroupCommitEvent(
        receiptId = "receipt-$sequence",
        groupId = groupIdText,
        epoch = epoch,
        commitSeq = sequence,
        claimedPriorEpoch = claimedPriorEpoch,
        supersedesSeq = supersedesSeq,
        supersededBySeq = supersededBySeq,
        commit = Base64.Default.encode("commit-$sequence".encodeToByteArray()),
        commitHash = "ab".repeat(32),
        welcome = "",
        senderAccountId = senderAccountId,
        senderDeviceId = senderDeviceId,
        recipientDeviceIds = listOf("device-someone-else"),
        acceptedAt = "2026-11-16T00:00:00Z",
    )

    /** Records both protocol cursors and provides bounded sequence-ordered pages. */
    private class FakeDirectory(
        private val groupIdText: String,
        private val pageFor: (Long, Long) -> List<MlsGroupCommitEvent>,
    ) : MlsDeviceDirectorySource {
        val requestedCursors = mutableListOf<Pair<Long, Long>>()
        var selfUpdateWelcome: String? = null
        var selfUpdateKeyPackages: List<String>? = null
        var acceptedSupersedesSeq: Long? = null
        var lastAcceptedReceipt: MlsGroupCommitReceipt? = null
        var conversationDevices: List<MlsConversationDeviceEntry>? = null
        var echoRows: List<MlsGroupStateEchoEntry>? = null
        var echoReads: Int = 0
            private set

        override suspend fun loadConversationDevices(
            conversationId: String,
        ): AppResult<List<MlsConversationDeviceEntry>, String> =
            conversationDevices?.let { AppResult.Success(it) } ?: AppResult.Failure("not configured")

        override suspend fun loadGroupStateEchoes(
            conversationId: String,
            groupId: String,
        ): AppResult<List<MlsGroupStateEchoEntry>, String> {
            echoReads++
            return echoRows?.let { AppResult.Success(it) } ?: AppResult.Failure("not configured")
        }

        override suspend fun acceptGroupCommit(
            conversationId: String,
            groupId: String,
            epoch: Long,
            commit: String,
            commitHash: String,
            welcome: String,
            senderDeviceId: String,
            keyPackages: List<String>,
            claimedPriorEpoch: Long,
            supersedesSeq: Long?,
        ): AppResult<MlsGroupCommitReceipt, String> {
            selfUpdateWelcome = welcome
            selfUpdateKeyPackages = keyPackages
            acceptedSupersedesSeq = supersedesSeq
            return MlsGroupCommitReceipt(
                receiptId = "self-update-receipt",
                groupId = groupId,
                epoch = epoch,
                commitSeq = (supersedesSeq ?: 0L) + 1L,
                claimedPriorEpoch = claimedPriorEpoch,
                supersedesSeq = supersedesSeq,
                commitHash = commitHash,
                acceptedAt = "2026-11-17T00:00:00Z",
            ).also { lastAcceptedReceipt = it }.let { AppResult.Success(it) }
        }

        override suspend fun loadDirectory(accountId: String): AppResult<List<DeviceDirectoryEntry>, String> =
            AppResult.Failure("not read by catch-up")

        override suspend fun loadHistory(deviceId: String): AppResult<List<DeviceKeyHistoryEntry>, String> =
            AppResult.Failure("not read by catch-up")

        override suspend fun loadOrCreateGroupId(conversationId: String): AppResult<String, String> =
            AppResult.Success(groupIdText)

        override suspend fun loadGroupCommitEventPage(
            conversationId: String,
            afterEpoch: Long,
            afterSequence: Long,
        ): AppResult<List<MlsGroupCommitEvent>, String> {
            requestedCursors += afterEpoch to afterSequence
            return AppResult.Success(pageFor(afterEpoch, afterSequence))
        }
    }

    /** Models the durable epoch separately from the in-call DS sequence cursor. */
    private class FakeNative(
        initialEpoch: Long?,
        private val outcomes: List<MlsNativeGroupCommitOutcome>,
        private val signsEchoes: Boolean = false,
    ) : MlsNativeOutgoingAdapter {
        var epochReads: Int = 0
            private set
        var commitAttempts: Int = 0
            private set
        var joinAttempts: Int = 0
            private set
        var currentEpoch: Long? = initialEpoch
            private set
        var groupCommitAttempts: Int = 0
            private set
        private var acceptedSelfUpdateCount: Long = 0
        private val selfUpdateHash = ByteArray(32) { 0xab.toByte() }

        override val enabled: Boolean get() = true

        override suspend fun currentGroupEpoch(
            accountId: String,
            deviceId: String,
            groupId: ByteArray,
        ): MlsNativeGroupEpoch {
            epochReads++
            groupId.fill(0)
            return currentEpoch?.let(MlsNativeGroupEpoch::Present) ?: MlsNativeGroupEpoch.Missing
        }

        override suspend fun currentEpochAuthenticatorFingerprint(
            accountId: String,
            deviceId: String,
            groupId: ByteArray,
        ): ByteArray? {
            val fingerprint = currentEpoch?.let { epoch -> ByteArray(32) { epoch.toByte() } }
            groupId.fill(0)
            return fingerprint
        }

        override suspend fun signGroupStateEcho(
            accountId: String,
            deviceId: String,
            groupId: ByteArray,
            acceptedEpoch: Long,
            commitSequence: Long,
            acceptedCommitHash: ByteArray,
        ): ByteArray? = if (signsEchoes) byteArrayOf(1, 2, 3) else null

        /** Signature checks are native's job; this fake isolates the coordinator's comparison path. */
        override suspend fun verifyGroupStateEcho(
            groupId: ByteArray,
            accountId: String,
            deviceId: String,
            epoch: Long,
            commitSequence: Long,
            commitHash: ByteArray,
            epochAuthenticatorFingerprint: ByteArray,
            trustedSigningKeyFingerprint: String,
            serializedEcho: ByteArray,
        ): Boolean = signsEchoes

        override suspend fun ensureGroup(
            accountId: String,
            deviceId: String,
            groupId: ByteArray,
            memberKeyPackages: List<ByteArray>,
        ): MlsNativeGroupLifecycle = MlsNativeGroupLifecycle(
            kind = MlsNativeGroupLifecycle.Kind.AlreadyPresent,
            epoch = currentEpoch ?: 0L,
            operationId = "",
            commit = ByteArray(0),
            commitHash = ByteArray(0),
            welcomes = emptyList(),
            committedLeafSet = byteArrayOf(1),
        )

        override suspend fun selfUpdateGroup(
            accountId: String,
            deviceId: String,
            groupId: ByteArray,
        ): MlsNativeGroupLifecycle = MlsNativeGroupLifecycle(
            kind = MlsNativeGroupLifecycle.Kind.SelfUpdated,
            epoch = (currentEpoch ?: 0L) + 1,
            operationId = "pending-self-update",
            commit = "serialized self-update commit".encodeToByteArray(),
            commitHash = selfUpdateHash,
            welcomes = emptyList(),
            committedLeafSet = byteArrayOf(1),
        )

        override suspend fun selfUpdateCount(
            accountId: String,
            deviceId: String,
            groupId: ByteArray,
        ): Long = acceptedSelfUpdateCount

        override suspend fun commitGroup(
            operationId: String,
            acceptedEpoch: Long,
            acceptedCommitHash: ByteArray,
        ): Boolean {
            groupCommitAttempts++
            if (operationId != "pending-self-update" ||
                !acceptedCommitHash.contentEquals(selfUpdateHash) || acceptedEpoch != (currentEpoch ?: 0L) + 1
            ) return false
            currentEpoch = acceptedEpoch
            acceptedSelfUpdateCount++
            return true
        }

        override suspend fun discardGroup(operationId: String): Boolean = true

        override suspend fun processExistingGroupCommit(
            accountId: String,
            deviceId: String,
            groupId: ByteArray,
            acceptedEpoch: Long,
            acceptedCommit: ByteArray,
            acceptedCommitHash: ByteArray,
            expectedSenderAccountId: String,
            expectedSenderDeviceId: String,
        ): MlsNativeGroupCommitOutcome {
            commitAttempts++
            groupId.fill(0)
            val outcome = outcomes.getOrNull(commitAttempts - 1)
                ?: MlsNativeGroupCommitOutcome.Unavailable
            if (outcome is MlsNativeGroupCommitOutcome.Applied) currentEpoch = outcome.lifecycle.epoch
            return outcome
        }

        override suspend fun joinGroup(
            accountId: String,
            deviceId: String,
            groupId: ByteArray,
            welcome: ByteArray,
            ratchetTree: ByteArray,
            acceptedEpoch: Long,
            acceptedCommit: ByteArray,
            acceptedCommitHash: ByteArray,
            expectedSenderAccountId: String,
            expectedSenderDeviceId: String,
        ): MlsNativeGroupCommitOutcome {
            joinAttempts++
            return MlsNativeGroupCommitOutcome.Unavailable
        }

        override suspend fun prepare(
            accountId: String,
            conversationId: String,
            localDeviceId: String,
            clientMessageId: String,
            groupId: ByteArray,
            plaintext: ByteArray,
        ): MlsNativeOutgoingCandidate? = null

        override suspend fun commit(operationId: String): Boolean = false

        override suspend fun confirmCommitted(groupId: ByteArray, serializedGroupState: ByteArray): Boolean = false

        override suspend fun discard(operationId: String): Boolean = false
    }

    private class FakeOwner(accountId: String?) : LocalDataOwner {
        override val userId: MutableStateFlow<String?> = MutableStateFlow(accountId)
    }

    private class FakeIdentity(private val deviceId: String) : DeviceIdentity {
        override fun deviceInfo(): LocalDeviceInfo = LocalDeviceInfo(
            deviceId = deviceId,
            deviceName = "catch-up witness",
            platform = DevicePlatform.ANDROID,
        )
    }

    private object UnreadableForkSuspicionStore : MlsForkSuspicionStore {
        override suspend fun read(deviceId: String, conversationId: String) = MlsForkSuspicionRead.Unavailable
        override suspend fun suspicions(deviceId: String): List<MlsForkSuspicion>? = null
        override suspend fun record(deviceId: String, suspicion: MlsForkSuspicion): Boolean = false
    }

    /** Empty queue: nothing to retry, nothing staged, so the catch-up loop is what actually runs. */
    private object EmptyAcknowledgementQueue : MlsWelcomeAcknowledgementStore {
        override suspend fun enqueue(entry: MlsWelcomeAcknowledgement): MlsWelcomeAcknowledgementMutation =
            MlsWelcomeAcknowledgementMutation.Applied

        override suspend fun markJoined(entry: MlsWelcomeAcknowledgement): MlsWelcomeAcknowledgementMutation =
            MlsWelcomeAcknowledgementMutation.Applied

        override suspend fun pending(): MlsWelcomeAcknowledgementPending =
            MlsWelcomeAcknowledgementPending.Available(emptyList())

        override suspend fun delete(entry: MlsWelcomeAcknowledgement): MlsWelcomeAcknowledgementMutation =
            MlsWelcomeAcknowledgementMutation.Applied
    }

    private class InMemoryKeyHistoryStorage : KeyHistoryStorage {
        private var text: String? = null
        override fun read(): String? = text
        override fun write(text: String) {
            this.text = text
        }
    }

    private class FakeAcknowledgementQueue(initial: List<MlsWelcomeAcknowledgement>) : MlsWelcomeAcknowledgementStore {
        val entries = initial.toMutableList()

        override suspend fun enqueue(entry: MlsWelcomeAcknowledgement): MlsWelcomeAcknowledgementMutation {
            if (entries.any { it.sameReceipt(entry) }) return MlsWelcomeAcknowledgementMutation.AlreadyExists
            entries += entry
            return MlsWelcomeAcknowledgementMutation.Applied
        }

        override suspend fun markJoined(entry: MlsWelcomeAcknowledgement): MlsWelcomeAcknowledgementMutation {
            val index = entries.indexOfFirst { it.sameReceipt(entry) }
            if (index < 0) return MlsWelcomeAcknowledgementMutation.Conflict
            entries[index] = entries[index].copy(joined = true)
            return MlsWelcomeAcknowledgementMutation.Applied
        }

        override suspend fun pending(): MlsWelcomeAcknowledgementPending =
            MlsWelcomeAcknowledgementPending.Available(entries.toList())

        override suspend fun delete(entry: MlsWelcomeAcknowledgement): MlsWelcomeAcknowledgementMutation {
            val index = entries.indexOfFirst { it.sameReceipt(entry) && it.joined == entry.joined }
            if (index < 0) return MlsWelcomeAcknowledgementMutation.Conflict
            entries.removeAt(index)
            return MlsWelcomeAcknowledgementMutation.Applied
        }
    }

    /**
     * A narrow lifecycle harness with independent epoch and sequence fixtures. Accepted test outcomes
     * still pass the coordinator's sender-binding check; rejected outcomes prove no epoch mutation.
     */
    private fun harness(
        dispatcher: CoroutineDispatcher,
        heldEpoch: MlsNativeGroupEpoch = MlsNativeGroupEpoch.Missing,
        nativeOutcomes: List<MlsNativeGroupCommitOutcome> = emptyList(),
        acknowledgements: MlsWelcomeAcknowledgementStore = EmptyAcknowledgementQueue,
        signsEchoes: Boolean = false,
        forkSuspicions: MlsForkSuspicionStore = InMemoryMlsForkSuspicionStore(),
        pageFor: (Long, Long) -> List<MlsGroupCommitEvent>,
    ): Harness {
        val directory = FakeDirectory(groupIdText = groupIdText, pageFor = pageFor)
        val native = FakeNative(
            initialEpoch = (heldEpoch as? MlsNativeGroupEpoch.Present)?.value,
            outcomes = nativeOutcomes,
            signsEchoes = signsEchoes,
        )
        val keyHistory = KeyHistoryRepository(InMemoryKeyHistoryStorage())
        val coordinator = MlsDeviceLifecycleCoordinator(
            source = directory,
            native = native,
            owner = FakeOwner(accountId),
            identity = FakeIdentity(myDeviceId),
            keyHistory = keyHistory,
            acknowledgements = acknowledgements,
            ioDispatcher = dispatcher,
            forkSuspicions = forkSuspicions,
        )
        return Harness(coordinator, directory, native, keyHistory)
    }

    private inner class Harness(
        val coordinator: MlsDeviceLifecycleCoordinator,
        val directory: FakeDirectory,
        val native: FakeNative,
        val keyHistory: KeyHistoryRepository,
    ) {
        /**
         * Approves the sender device's pin and serves its echo for epoch 6 / seq 1. The fake native
         * authenticator for epoch 6 is 32 bytes of 0x06, so any other [authenticatorByte] diverges.
         */
        fun trustPeerAndServeEcho(authenticatorByte: Int, served: Boolean = true) {
            val fingerprint = "SHA256:" + "C".repeat(64)
            val peer = DeviceKeyRecord(senderAccountId, senderDeviceId, 1, fingerprint)
            keyHistory.observe(peer)
            keyHistory.approve(peer.accountId, peer.deviceId, peer.keyVersion, peer.signingKeyFingerprint)
            directory.conversationDevices = listOf(
                deviceEntry(accountId, myDeviceId, "SHA256:" + "D".repeat(64)),
                deviceEntry(senderAccountId, senderDeviceId, fingerprint),
            )
            directory.echoRows = if (!served) {
                emptyList()
            } else {
                listOf(
                    MlsGroupStateEchoEntry(
                        accountId = senderAccountId,
                        deviceId = senderDeviceId,
                        keyVersion = 1,
                        signingKeyFingerprint = fingerprint,
                        epoch = 6,
                        commitSequence = 1,
                        commitHash = "ab".repeat(32),
                        serializedEcho = Base64.Default.encode(peerEchoFrame(authenticatorByte)),
                        updatedAt = "2026-11-23T00:00:00Z",
                    ),
                )
            }
        }

        private fun deviceEntry(account: String, device: String, fingerprint: String) =
            MlsConversationDeviceEntry(
                accountId = account,
                deviceId = device,
                keyVersion = 1,
                ciphersuite = DeviceBindingFormat.SUPPORTED_CIPHERSUITES.single(),
                signingKeyFingerprint = fingerprint,
                lifecycle = DeviceLifecycle.Active,
            )

        private fun peerEchoFrame(authenticatorByte: Int): ByteArray {
            val fields = listOf(
                "group-under-test".encodeToByteArray(),
                senderAccountId.encodeToByteArray(),
                senderDeviceId.encodeToByteArray(),
                6L.toU64(),
                1L.toU64(),
                ByteArray(32) { 0xab.toByte() },
                ByteArray(32) { authenticatorByte.toByte() },
                ByteArray(32) { 0xcc.toByte() },
                ByteArray(64) { 0xdd.toByte() },
            )
            return byteArrayOf(1) + fields.fold(ByteArray(0)) { out, field ->
                val size = field.size
                out + byteArrayOf(
                    (size ushr 24).toByte(),
                    (size ushr 16).toByte(),
                    (size ushr 8).toByte(),
                    size.toByte(),
                ) + field
            }
        }

        private fun Long.toU64(): ByteArray = ByteArray(8) { index -> (this ushr (56 - index * 8)).toByte() }
    }
}
