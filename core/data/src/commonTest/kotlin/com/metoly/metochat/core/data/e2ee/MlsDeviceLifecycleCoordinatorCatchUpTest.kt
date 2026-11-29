@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.data.device.DeviceDirectoryEntry
import com.metoly.metochat.core.data.device.DeviceBinding
import com.metoly.metochat.core.data.device.MlsKeyPackageEntry
import com.metoly.metochat.core.data.device.DeviceLifecycle
import com.metoly.metochat.core.data.device.DeviceKeyRecord
import com.metoly.metochat.core.data.device.MlsConversationDeviceEntry
import com.metoly.metochat.core.data.device.MlsGroupStateEchoEntry
import com.metoly.metochat.core.data.device.DeviceKeyHistoryEntry
import com.metoly.metochat.core.data.device.DeviceBindingFormat
import com.metoly.metochat.core.data.device.DeviceBindingPayload
import com.metoly.metochat.core.data.device.KeyHistoryRepository
import com.metoly.metochat.core.data.device.KeyHistoryStorage
import com.metoly.metochat.core.data.device.MlsDeviceDirectorySource
import com.metoly.metochat.core.data.device.MlsGroupCommitEvent
import com.metoly.metochat.core.data.device.MlsGroupCommitReceipt
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.model.user.LocalDeviceInfo
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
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
    fun outgoingPreparationStopsBeforeDirectoryOnKnownOrUnavailableVerdict() = runTest {
        val suspectedStore = InMemoryMlsForkSuspicionStore()
        val suspicion = MlsForkSuspicion(conversationId, 5, setOf(senderAccountId to senderDeviceId))
        assertTrue(suspectedStore.record(myDeviceId, suspicion))
        val vault = FakeVerdictVault()
        assertTrue(ProtectedMlsForkSuspicionStore(vault, ownerId = { accountId }).record(myDeviceId, suspicion))
        val reopenedStore = ProtectedMlsForkSuspicionStore(vault, ownerId = { accountId })
        val unavailable = object : MlsForkSuspicionStore {
            override suspend fun read(deviceId: String, conversationId: String) = MlsForkSuspicionRead.Unavailable
            override suspend fun suspicions(deviceId: String): List<MlsForkSuspicion>? = null
            override suspend fun record(deviceId: String, suspicion: MlsForkSuspicion) = false
        }
        val throwing = object : MlsForkSuspicionStore {
            override suspend fun read(deviceId: String, conversationId: String): MlsForkSuspicionRead = error("unreadable")
            override suspend fun suspicions(deviceId: String): List<MlsForkSuspicion>? = null
            override suspend fun record(deviceId: String, suspicion: MlsForkSuspicion) = false
        }
        for (store in listOf(suspectedStore, reopenedStore, unavailable, throwing)) {
            val acknowledgements = FakeAcknowledgementQueue(emptyList())
            val h = harness(dispatcher = UnconfinedTestDispatcher(testScheduler), acknowledgements = acknowledgements, suspicions = store) { _, _ -> emptyList() }
            repeat(2) { assertEquals(null, h.coordinator.ensureConversation(conversationId)) }
            assertEquals(0, acknowledgements.pendingCalls)
            assertEquals(0, h.directory.directoryReads)
            assertTrue(h.directory.requestedCursors.isEmpty())
            assertEquals(0, h.native.epochReads)
            assertEquals(0, h.native.groupCommitAttempts)
        }
        assertEquals(suspicion, (suspectedStore.read(myDeviceId, conversationId) as MlsForkSuspicionRead.Suspected).suspicion)
        assertEquals(suspicion, (reopenedStore.read(myDeviceId, conversationId) as MlsForkSuspicionRead.Suspected).suspicion)
    }

    @Test
    fun cancelledVerdictReadDoesNotContinuePreparation() = runTest {
        val cancelling = object : MlsForkSuspicionStore {
            override suspend fun read(deviceId: String, conversationId: String): MlsForkSuspicionRead =
                throw CancellationException("cancelled during verdict read")
            override suspend fun suspicions(deviceId: String): List<MlsForkSuspicion>? = null
            override suspend fun record(deviceId: String, suspicion: MlsForkSuspicion) = false
        }
        val h = harness(dispatcher = UnconfinedTestDispatcher(testScheduler), suspicions = cancelling) { _, _ -> emptyList() }
        assertFailsWith<CancellationException> { h.coordinator.ensureConversation(conversationId) }
        assertEquals(0, h.directory.directoryReads)
        assertTrue(h.directory.requestedCursors.isEmpty())
        assertEquals(0, h.native.epochReads)
    }

    @Test
    fun outgoingPreparationDoesNotTreatAnotherConversationAsSuspected() = runTest {
        val store = InMemoryMlsForkSuspicionStore()
        assertTrue(store.record(myDeviceId, MlsForkSuspicion("other-conversation", 5, setOf(senderAccountId to senderDeviceId))))
        val acknowledgements = FakeAcknowledgementQueue(emptyList())
        val h = harness(dispatcher = UnconfinedTestDispatcher(testScheduler), acknowledgements = acknowledgements, suspicions = store) { _, _ -> emptyList() }

        // The fake directory refuses here, proving only that this preflight allowed this conversation
        // to reach it; None is not proof of consistency or end-to-end send success.
        assertEquals(null, h.coordinator.ensureConversation(conversationId))
        assertEquals(1, acknowledgements.pendingCalls)
        assertEquals(1, h.directory.directoryReads)
        assertTrue(h.directory.requestedCursors.isEmpty())
    }

    @Test
    fun preparedMessagePreflightsRefuseKnownOrUnreadableVerdictsBeforeEpochWork() = runTest {
        val suspected = InMemoryMlsForkSuspicionStore()
        assertTrue(suspected.record(myDeviceId, MlsForkSuspicion(conversationId, 5, setOf(senderAccountId to senderDeviceId))))
        val unavailable = object : MlsForkSuspicionStore {
            override suspend fun read(deviceId: String, conversationId: String) = MlsForkSuspicionRead.Unavailable
            override suspend fun suspicions(deviceId: String): List<MlsForkSuspicion>? = null
            override suspend fun record(deviceId: String, suspicion: MlsForkSuspicion) = false
        }
        val throwing = object : MlsForkSuspicionStore {
            override suspend fun read(deviceId: String, conversationId: String): MlsForkSuspicionRead = error("unreadable")
            override suspend fun suspicions(deviceId: String): List<MlsForkSuspicion>? = null
            override suspend fun record(deviceId: String, suspicion: MlsForkSuspicion) = false
        }
        val checkpoint = MlsCommittedLeafSetCheckpoint(epoch = 5, leaves = emptyList())
        for (store in listOf(suspected, unavailable, throwing)) {
            val h = harness(dispatcher = UnconfinedTestDispatcher(testScheduler), suspicions = store) { _, _ -> emptyList() }
            assertFalse(h.coordinator.validateCommittedLeafSet(conversationId, byteArrayOf(1), checkpoint, 5))
            assertFalse(h.coordinator.maySubmitPreparedMessage(conversationId, accountId, myDeviceId))
            assertEquals(0, h.native.epochReads)
            assertEquals(0, h.directory.directoryReads)
        }
    }

    @Test
    fun checkpointKeyHistoryCancellationPropagatesAndOrdinaryFailureRefuses() = runTest {
        val checkpoint = MlsCommittedLeafSetCheckpoint(epoch = 5, leaves = emptyList())
        for (cancel in listOf(true, false)) {
            var reads = 0
            val storage = object : KeyHistoryStorage {
                override fun read(): String? {
                    reads++
                    if (cancel) throw CancellationException("history cancelled")
                    error("history unavailable")
                }
                override fun write(text: String) = Unit
            }
            val h = harness(
                dispatcher = UnconfinedTestDispatcher(testScheduler),
                heldEpoch = MlsNativeGroupEpoch.Present(5),
                historyStorage = storage,
            ) { _, _ -> emptyList() }
            if (cancel) assertFailsWith<CancellationException> {
                h.coordinator.validateCommittedLeafSet(conversationId, byteArrayOf(1), checkpoint, 5)
            } else assertFalse(h.coordinator.validateCommittedLeafSet(conversationId, byteArrayOf(1), checkpoint, 5))
            assertTrue(reads > 0)
        }
    }

    @Test
    fun preparedMessagePreflightsPropagateVerdictCancellationAndBindOwnerDevice() = runTest {
        val cancelling = object : MlsForkSuspicionStore {
            override suspend fun read(deviceId: String, conversationId: String): MlsForkSuspicionRead =
                throw CancellationException("cancelled verdict")
            override suspend fun suspicions(deviceId: String): List<MlsForkSuspicion>? = null
            override suspend fun record(deviceId: String, suspicion: MlsForkSuspicion) = false
        }
        val cancelled = harness(dispatcher = UnconfinedTestDispatcher(testScheduler), suspicions = cancelling) { _, _ -> emptyList() }
        val checkpoint = MlsCommittedLeafSetCheckpoint(epoch = 5, leaves = emptyList())
        assertFailsWith<CancellationException> { cancelled.coordinator.validateCommittedLeafSet(conversationId, byteArrayOf(1), checkpoint, 5) }
        assertFailsWith<CancellationException> { cancelled.coordinator.maySubmitPreparedMessage(conversationId, accountId, myDeviceId) }
        assertEquals(0, cancelled.native.epochReads)

        val otherVerdict = InMemoryMlsForkSuspicionStore()
        assertTrue(otherVerdict.record(myDeviceId, MlsForkSuspicion("other", 5, setOf(senderAccountId to senderDeviceId))))
        val h = harness(dispatcher = UnconfinedTestDispatcher(testScheduler), suspicions = otherVerdict) { _, _ -> emptyList() }
        assertTrue(h.coordinator.maySubmitPreparedMessage(conversationId, accountId, myDeviceId))
        assertFalse(h.coordinator.maySubmitPreparedMessage(conversationId, "wrong-owner", myDeviceId))
        assertFalse(h.coordinator.maySubmitPreparedMessage(conversationId, accountId, "wrong-device"))
        assertFalse(h.coordinator.maySubmitPreparedMessage("", accountId, myDeviceId))
    }

    @Test
    fun incomingCatchUpAndDirectJoinRefuseKnownUnreadableOrCancelledVerdict() = runTest {
        val known = InMemoryMlsForkSuspicionStore()
        assertTrue(known.record(myDeviceId, MlsForkSuspicion(conversationId, 5, setOf(senderAccountId to senderDeviceId))))
        val unavailable = object : MlsForkSuspicionStore {
            override suspend fun read(deviceId: String, conversationId: String) = MlsForkSuspicionRead.Unavailable
            override suspend fun suspicions(deviceId: String): List<MlsForkSuspicion>? = null
            override suspend fun record(deviceId: String, suspicion: MlsForkSuspicion) = false
        }
        val throwing = object : MlsForkSuspicionStore {
            override suspend fun read(deviceId: String, conversationId: String): MlsForkSuspicionRead = error("verdict unreadable")
            override suspend fun suspicions(deviceId: String): List<MlsForkSuspicion>? = null
            override suspend fun record(deviceId: String, suspicion: MlsForkSuspicion) = false
        }
        val event = commitEvent(sequence = 1, epoch = 6, claimedPriorEpoch = 5)
        for (store in listOf(known, unavailable, throwing)) {
            val acks = FakeAcknowledgementQueue(emptyList())
            val h = harness(dispatcher = UnconfinedTestDispatcher(testScheduler), heldEpoch = MlsNativeGroupEpoch.Present(5), suspicions = store, acknowledgements = acks) { _, _ -> emptyList() }
            assertFalse(h.coordinator.synchronizeAcceptedEvents(conversationId))
            assertFalse(h.coordinator.joinAcceptedEvent(conversationId, event))
            assertEquals(0, acks.pendingCalls)
            assertEquals(0, h.native.epochReads)
            assertEquals(0, h.native.commitAttempts)
            assertTrue(h.directory.requestedCursors.isEmpty())
        }
        val cancelled = object : MlsForkSuspicionStore {
            override suspend fun read(deviceId: String, conversationId: String): MlsForkSuspicionRead = throw CancellationException("cancelled verdict")
            override suspend fun suspicions(deviceId: String): List<MlsForkSuspicion>? = null
            override suspend fun record(deviceId: String, suspicion: MlsForkSuspicion) = false
        }
        val h = harness(dispatcher = UnconfinedTestDispatcher(testScheduler), suspicions = cancelled) { _, _ -> emptyList() }
        assertFailsWith<CancellationException> { h.coordinator.synchronizeAcceptedEvents(conversationId) }
        assertFailsWith<CancellationException> { h.coordinator.joinAcceptedEvent(conversationId, event) }
        assertEquals(0, h.native.epochReads)

        val other = InMemoryMlsForkSuspicionStore()
        assertTrue(other.record(myDeviceId, MlsForkSuspicion("other", 5, setOf(senderAccountId to senderDeviceId))))
        val allowed = harness(dispatcher = UnconfinedTestDispatcher(testScheduler), heldEpoch = MlsNativeGroupEpoch.Present(5), suspicions = other) { _, _ -> emptyList() }
        assertTrue(allowed.coordinator.synchronizeAcceptedEvents(conversationId))
        val superseded = event.copy(supersededBySeq = 2)
        assertTrue(allowed.coordinator.joinAcceptedEvent(conversationId, superseded))
    }

    @Test
    fun catchUpDoesNotAuthorizeReceiveAfterImmediateUpdateObservesForkOrUnknownAccept() = runTest {
        val schedules = object : MlsSelfUpdateCadenceStore by UnavailableMlsSelfUpdateCadenceStore {
            override suspend fun schedule(deviceId: String, conversationId: String) =
                MlsSelfUpdateSchedule(conversationId, null, immediate = true)
            override suspend fun recordForkIncident(deviceId: String, conversationId: String, epoch: Long, divergentPeerCount: Int, detectedAtMillis: Long): Boolean = false
        }
        val fork = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler), heldEpoch = MlsNativeGroupEpoch.Present(5),
            suspicions = RefusingVerdictStore(), schedules = schedules, echoMode = EchoMode.Divergent,
        ) { _, _ -> emptyList() }
        assertFalse(fork.coordinator.synchronizeAcceptedEvents(conversationId))
        assertEquals(6L, fork.native.currentEpoch) // the update did apply; divergence still blocks receive
        assertEquals(1, fork.native.groupCommitAttempts)
        assertEquals(0, fork.native.discardGroupCalls)

        val uncertain = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler), heldEpoch = MlsNativeGroupEpoch.Present(5),
            schedules = schedules, acceptMode = AcceptMode.Failure,
        ) { _, _ -> emptyList() }
        assertFalse(uncertain.coordinator.synchronizeAcceptedEvents(conversationId))
        assertEquals(1, uncertain.directory.acceptCalls)
        assertEquals(0, uncertain.native.groupCommitAttempts)
        assertEquals(0, uncertain.native.discardGroupCalls)

        val matching = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler), heldEpoch = MlsNativeGroupEpoch.Present(5),
            schedules = schedules, echoMode = EchoMode.Matching,
        ) { _, _ -> emptyList() }
        assertTrue(matching.coordinator.synchronizeAcceptedEvents(conversationId))
        assertEquals(6L, matching.native.currentEpoch)
    }

    @Test
    fun directJoinDoesNotClaimReadyAfterItsForcedUpdateHasUnknownOutcome() = runTest {
        val event = commitEvent(1, 6, 5).copy(recipientDeviceIds = listOf(myDeviceId))
        val staged = MlsWelcomeAcknowledgement(conversationId, event.receiptId, event.groupId, event.epoch, event.commitHash, myDeviceId, joined = true)
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler), heldEpoch = MlsNativeGroupEpoch.Present(6),
            acknowledgements = FakeAcknowledgementQueue(listOf(staged)), acceptMode = AcceptMode.Failure,
        ) { _, _ -> emptyList() }
        assertFalse(h.coordinator.joinAcceptedEvent(conversationId, event))
        assertEquals(1, h.directory.acceptCalls)
        assertEquals(0, h.native.discardGroupCalls)
    }

    @Test
    fun catchUpRejectsOwnerOrDeviceChangesDuringPageRead() = runTest {
        val owner = FakeOwner(accountId)
        val accountChanged = harness(dispatcher = UnconfinedTestDispatcher(testScheduler), owner = owner,
            heldEpoch = MlsNativeGroupEpoch.Present(5)) { _, _ ->
            owner.userId.value = "different-account"
            emptyList()
        }
        assertFalse(accountChanged.coordinator.synchronizeAcceptedEvents(conversationId))
        assertEquals(0, accountChanged.directory.acceptCalls)

        var currentDevice = myDeviceId
        val identity = object : DeviceIdentity {
            override fun deviceInfo() = LocalDeviceInfo(currentDevice, "changing device", DevicePlatform.ANDROID)
        }
        val deviceChanged = harness(dispatcher = UnconfinedTestDispatcher(testScheduler), identity = identity,
            heldEpoch = MlsNativeGroupEpoch.Present(5)) { _, _ ->
            currentDevice = "different-device"
            emptyList()
        }
        assertFalse(deviceChanged.coordinator.synchronizeAcceptedEvents(conversationId))
        assertEquals(0, deviceChanged.directory.acceptCalls)
    }

    @Test
    fun postflightDoesNotConvertCancellationOrUnavailableVerdictToReady() = runTest {
        for (cancel in listOf(false, true)) {
            var reads = 0
            val store = object : MlsForkSuspicionStore {
                override suspend fun read(deviceId: String, conversationId: String): MlsForkSuspicionRead {
                    reads++
                    if (reads < 3) return MlsForkSuspicionRead.None
                    if (cancel) throw CancellationException("postflight cancelled")
                    return MlsForkSuspicionRead.Unavailable
                }
                override suspend fun suspicions(deviceId: String): List<MlsForkSuspicion>? = null
                override suspend fun record(deviceId: String, suspicion: MlsForkSuspicion) = false
            }
            val h = harness(dispatcher = UnconfinedTestDispatcher(testScheduler), suspicions = store,
                heldEpoch = MlsNativeGroupEpoch.Present(5)) { _, _ -> emptyList() }
            if (cancel) assertFailsWith<CancellationException> { h.coordinator.synchronizeAcceptedEvents(conversationId) }
            else assertFalse(h.coordinator.synchronizeAcceptedEvents(conversationId))
            assertEquals(3, reads)
        }
    }

    @Test
    fun failedVerdictWriteStillFencesTheObservedConversationInThisCoordinatorOnly() = runTest {
        val verdicts = RefusingVerdictStore()
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5),
            suspicions = verdicts,
            schedules = ThrowingIncidentStore(),
            echoMode = EchoMode.Divergent,
            freshMembershipCommit = true,
        ) { _, _ -> emptyList() }
        assertEquals(null, h.coordinator.ensureConversation(conversationId))
        assertEquals(1, verdicts.writes)
        assertEquals(6L, h.native.currentEpoch)
        val checkpoint = MlsCommittedLeafSetCheckpoint(epoch = 6, leaves = emptyList())
        val event = commitEvent(sequence = 2, epoch = 7, claimedPriorEpoch = 6)
        assertFalse(h.coordinator.synchronizeAcceptedEvents(conversationId))
        assertFalse(h.coordinator.joinAcceptedEvent(conversationId, event))
        assertEquals(null, h.coordinator.performSelfUpdate(conversationId))
        assertEquals(MlsRejectedCommitRecoveryResult.Refused, h.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId))
        assertFalse(h.coordinator.validateCommittedLeafSet(conversationId, byteArrayOf(1), checkpoint, 6))
        assertFalse(h.coordinator.maySubmitPreparedMessage(conversationId, accountId, myDeviceId))
        assertTrue(h.coordinator.maySubmitPreparedMessage("other", accountId, myDeviceId))
        assertEquals(1, h.native.groupCommitAttempts)
        assertEquals(0, h.native.discardGroupCalls)
        // A different coordinator shares no memory barrier; the failed store returns None.
        val restarted = harness(dispatcher = UnconfinedTestDispatcher(testScheduler), suspicions = verdicts) { _, _ -> emptyList() }
        assertTrue(restarted.coordinator.maySubmitPreparedMessage(conversationId, accountId, myDeviceId))
    }

    @Test
    fun observedDivergenceSurvivesCancellationBeforeVerdictWriteInThisCoordinator() = runTest {
        val verdicts = RefusingVerdictStore()
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5),
            suspicions = verdicts,
            echoMode = EchoMode.Divergent,
            freshMembershipCommit = true,
            nowMillis = { throw CancellationException("clock cancelled") },
        ) { _, _ -> emptyList() }
        assertFailsWith<CancellationException> { h.coordinator.ensureConversation(conversationId) }
        assertEquals(0, verdicts.writes)
        assertEquals(6L, h.native.currentEpoch)
        assertFalse(h.coordinator.maySubmitPreparedMessage(conversationId, accountId, myDeviceId))
        assertFalse(h.coordinator.synchronizeAcceptedEvents(conversationId))
    }

    @Test
    fun ambiguousAcceptanceQuarantinesEachLocalCommitPathWithoutDiscardOrSameInstanceRetry() = runTest {
        val rejected = commitEvent(sequence = 7, epoch = 6, claimedPriorEpoch = 5)
        for (path in listOf("membership", "self-update", "recovery")) {
            for (mode in listOf(AcceptMode.Failure, AcceptMode.Mismatch, AcceptMode.BlankReceipt, AcceptMode.Cancel, AcceptMode.Throw)) {
                val h = harness(
                    dispatcher = UnconfinedTestDispatcher(testScheduler), heldEpoch = MlsNativeGroupEpoch.Present(5),
                    nativeOutcomes = if (path == "recovery") listOf(MlsNativeGroupCommitOutcome.Rejected) else emptyList(),
                    freshMembershipCommit = path == "membership", acceptMode = mode,
                ) { epoch, sequence ->
                    if (path == "recovery" && epoch == 5L && sequence < rejected.commitSeq) listOf(rejected) else emptyList()
                }
                suspend fun attempt() {
                    when (path) {
                        "membership" -> assertEquals(null, h.coordinator.ensureConversation(conversationId))
                        "self-update" -> assertEquals(MlsSelfUpdateProposalResult.Refused, h.coordinator.proposeSelfUpdate(conversationId))
                        else -> assertEquals(MlsRejectedCommitRecoveryResult.Refused, h.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId))
                    }
                }
                when (mode) {
                    AcceptMode.Cancel -> assertFailsWith<CancellationException> { attempt() }
                    AcceptMode.Throw -> assertFailsWith<IllegalStateException> { attempt() }
                    else -> attempt()
                }
                assertEquals(1, h.directory.acceptCalls, "$path / $mode")
                assertNotNull(h.directory.lastAcceptedReceipt) // the fake DS recorded an acceptance first
                assertEquals(0, h.native.discardGroupCalls, "$path / $mode")
                assertEquals(0, h.native.groupCommitAttempts, "$path / $mode")
                assertEquals(5L, h.native.currentEpoch)
                val pages = h.directory.requestedCursors.size
                assertFalse(h.coordinator.maySubmitPreparedMessage(conversationId, accountId, myDeviceId))
                assertFalse(h.coordinator.synchronizeAcceptedEvents(conversationId))
                assertFalse(h.coordinator.joinAcceptedEvent(conversationId, commitEvent(8, 6, 5)))
                assertEquals(null, h.coordinator.ensureConversation(conversationId))
                assertEquals(MlsSelfUpdateProposalResult.Refused, h.coordinator.proposeSelfUpdate(conversationId))
                assertEquals(MlsRejectedCommitRecoveryResult.Refused, h.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId))
                assertTrue(h.coordinator.maySubmitPreparedMessage("other", accountId, myDeviceId))
                assertEquals(1, h.directory.acceptCalls)
                assertEquals(pages, h.directory.requestedCursors.size)
            }
        }
        // This is deliberately only same-instance fencing: recreation loses the volatile quarantine.
        val recreated = harness(dispatcher = UnconfinedTestDispatcher(testScheduler)) { _, _ -> emptyList() }
        assertTrue(recreated.coordinator.maySubmitPreparedMessage(conversationId, accountId, myDeviceId))
    }

    @Test
    fun interruptedNativeFlushAfterExactAcceptanceKeepsSameInstanceQuarantine() = runTest {
        val rejected = commitEvent(sequence = 7, epoch = 6, claimedPriorEpoch = 5)
        for (path in listOf("membership", "self-update", "recovery")) {
            for (mode in listOf(CommitMode.ApplyThenCancel, CommitMode.ApplyThenThrow)) {
                val h = harness(
                    dispatcher = UnconfinedTestDispatcher(testScheduler), heldEpoch = MlsNativeGroupEpoch.Present(5),
                    nativeOutcomes = if (path == "recovery") listOf(MlsNativeGroupCommitOutcome.Rejected) else emptyList(),
                    freshMembershipCommit = path == "membership", commitMode = mode,
                ) { epoch, sequence ->
                    if (path == "recovery" && epoch == 5L && sequence < rejected.commitSeq) listOf(rejected) else emptyList()
                }
                suspend fun attempt() {
                    when (path) {
                        "membership" -> h.coordinator.ensureConversation(conversationId)
                        "self-update" -> h.coordinator.proposeSelfUpdate(conversationId)
                        else -> h.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId)
                    }
                }
                if (mode == CommitMode.ApplyThenCancel) assertFailsWith<CancellationException> { attempt() }
                else assertFailsWith<IllegalStateException> { attempt() }
                assertEquals(1, h.directory.acceptCalls)
                assertEquals(1, h.native.groupCommitAttempts)
                assertEquals(6L, h.native.currentEpoch) // fake intentionally simulates an applied-but-interrupted result
                assertEquals(0, h.native.discardGroupCalls)
                assertFalse(h.coordinator.maySubmitPreparedMessage(conversationId, accountId, myDeviceId))
                assertFalse(h.coordinator.synchronizeAcceptedEvents(conversationId))
                assertEquals(null, h.coordinator.ensureConversation(conversationId))
                assertEquals(1, h.directory.acceptCalls)
                assertEquals(1, h.native.groupCommitAttempts)
            }
        }
    }

    @Test
    fun interruptedPendingReceiptRetryAlsoRemainsQuarantined() = runTest {
        val rejected = commitEvent(sequence = 7, epoch = 6, claimedPriorEpoch = 5)
        for (path in listOf("membership", "self-update", "recovery")) {
            for (mode in listOf(CommitMode.ApplyThenCancel, CommitMode.ApplyThenThrow)) {
                val h = harness(
                    dispatcher = UnconfinedTestDispatcher(testScheduler), heldEpoch = MlsNativeGroupEpoch.Present(5),
                    nativeOutcomes = if (path == "recovery") listOf(MlsNativeGroupCommitOutcome.Rejected) else emptyList(),
                    freshMembershipCommit = path == "membership", failFirstGroupCommit = true, commitMode = mode,
                ) { epoch, sequence ->
                    if (path == "recovery" && epoch == 5L && sequence < rejected.commitSeq) listOf(rejected) else emptyList()
                }
                suspend fun attempt() {
                    when (path) {
                        "membership" -> h.coordinator.ensureConversation(conversationId)
                        "self-update" -> h.coordinator.proposeSelfUpdate(conversationId)
                        else -> h.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId)
                    }
                }
                attempt() // accepted receipt retained after false native flush
                assertEquals(1, h.directory.acceptCalls)
                assertEquals(1, h.native.groupCommitAttempts)
                if (mode == CommitMode.ApplyThenCancel) assertFailsWith<CancellationException> { attempt() }
                else assertFailsWith<IllegalStateException> { attempt() }
                assertEquals(6L, h.native.currentEpoch)
                assertFalse(h.coordinator.maySubmitPreparedMessage(conversationId, accountId, myDeviceId))
                assertFalse(h.coordinator.synchronizeAcceptedEvents(conversationId))
                assertEquals(null, h.coordinator.ensureConversation(conversationId))
                assertEquals(1, h.directory.acceptCalls)
                assertEquals(2, h.native.groupCommitAttempts)
                assertEquals(0, h.native.discardGroupCalls)
            }
        }
    }

    @Test
    fun ambiguousFalseNativeFlushNeverRetriesOnSameCoordinator() = runTest {
        val rejected = commitEvent(sequence = 7, epoch = 6, claimedPriorEpoch = 5)
        for (path in listOf("membership", "self-update", "recovery")) {
            for (pending in listOf(false, true)) {
                val h = harness(
                    dispatcher = UnconfinedTestDispatcher(testScheduler), heldEpoch = MlsNativeGroupEpoch.Present(5),
                    nativeOutcomes = if (path == "recovery") listOf(MlsNativeGroupCommitOutcome.Rejected) else emptyList(),
                    freshMembershipCommit = path == "membership", failFirstGroupCommit = pending,
                    commitMode = CommitMode.ApplyThenFalse,
                ) { epoch, sequence ->
                    if (path == "recovery" && epoch == 5L && sequence < rejected.commitSeq) listOf(rejected) else emptyList()
                }
                suspend fun attempt() {
                    when (path) {
                        "membership" -> assertEquals(null, h.coordinator.ensureConversation(conversationId))
                        "self-update" -> assertEquals(MlsSelfUpdateProposalResult.Refused, h.coordinator.proposeSelfUpdate(conversationId))
                        else -> assertEquals(MlsRejectedCommitRecoveryResult.Refused, h.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId))
                    }
                }
                attempt() // pending case first returns a proven pre-call refusal
                if (pending) attempt() // next flush mutates then returns false
                assertEquals(6L, h.native.currentEpoch)
                assertEquals(if (pending) 2 else 1, h.native.groupCommitAttempts)
                assertEquals(1, h.directory.acceptCalls)
                assertFalse(h.coordinator.maySubmitPreparedMessage(conversationId, accountId, myDeviceId))
                assertFalse(h.coordinator.synchronizeAcceptedEvents(conversationId))
                val epochReads = h.native.epochReads
                assertEquals(MlsSelfUpdateProbeResult.Refused("commit_state_unknown"), h.coordinator.inspectSnapshot(conversationId))
                assertEquals(null, h.coordinator.snapshot(conversationId))
                assertEquals(null, h.coordinator.selfUpdateCountConversation(conversationId))
                assertEquals(epochReads, h.native.epochReads)
                assertEquals(null, h.coordinator.ensureConversation(conversationId))
                assertEquals(MlsSelfUpdateProposalResult.Refused, h.coordinator.proposeSelfUpdate(conversationId))
                assertEquals(MlsRejectedCommitRecoveryResult.Refused, h.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId))
                assertEquals(if (pending) 2 else 1, h.native.groupCommitAttempts)
                assertEquals(0, h.native.discardGroupCalls)
            }
        }
    }

    @Test
    fun legacyBooleanNativeAdapterFalseMeansUnknownNotNotStarted() = runTest {
        assertEquals(
            MlsGroupCommitFlushResult.Unknown,
            UnavailableMlsNativeOutgoingAdapter.commitGroupChecked("operation", 6, ByteArray(32)),
        )
    }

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
    fun freshRejectedRecoveryReportsAppliedCommitAndDivergenceEvenIfVerdictWriteFails() = runTest {
        val rejected = commitEvent(sequence = 7L, epoch = 6L, claimedPriorEpoch = 5L)
        val verdicts = RefusingVerdictStore()
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            nativeOutcomes = listOf(MlsNativeGroupCommitOutcome.Rejected),
            suspicions = verdicts,
            echoMode = EchoMode.Divergent,
        ) { epoch, sequence ->
            if (epoch == 5L && sequence < rejected.commitSeq) listOf(rejected) else emptyList()
        }
        assertEquals(MlsRejectedCommitRecoveryResult.DivergentAfterApply(true), h.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId))
        assertEquals(1, verdicts.writes)
        assertEquals(6L, h.native.currentEpoch)
        assertEquals(1, h.native.groupCommitAttempts)
        assertEquals(0, h.native.discardGroupCalls)
        assertEquals(7L, h.directory.lastAcceptedReceipt?.supersedesSeq)
    }

    @Test
    fun pendingRecoveryDivergenceReportsAppliedRecoveryAndStopsBeforeCatchUp() = runTest {
        val rejected = commitEvent(sequence = 7L, epoch = 6L, claimedPriorEpoch = 5L)
        val verdicts = RefusingVerdictStore()
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            nativeOutcomes = listOf(MlsNativeGroupCommitOutcome.Rejected),
            suspicions = verdicts,
            echoMode = EchoMode.Divergent,
            failFirstGroupCommit = true,
        ) { epoch, sequence ->
            if (epoch == 5L && sequence < rejected.commitSeq) listOf(rejected) else emptyList()
        }
        assertEquals(MlsRejectedCommitRecoveryResult.Refused, h.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId))
        val pageCount = h.directory.requestedCursors.size
        assertEquals(MlsRejectedCommitRecoveryResult.DivergentAfterApply(true, pending = true), h.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId))
        assertEquals(pageCount, h.directory.requestedCursors.size)
        assertEquals(1, verdicts.writes)
        assertEquals(6L, h.native.currentEpoch)
        assertEquals(2, h.native.groupCommitAttempts)
        assertEquals(0, h.native.discardGroupCalls)
        assertEquals(null, h.coordinator.ensureConversation(conversationId))
        assertEquals(2, h.native.groupCommitAttempts)
    }

    @Test
    fun pendingNonRecoveryDivergenceDoesNotClaimARecoveryCommitWasApplied() = runTest {
        val verdicts = RefusingVerdictStore()
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            suspicions = verdicts,
            echoMode = EchoMode.Divergent,
            failFirstGroupCommit = true,
        ) { _, _ -> emptyList() }
        assertEquals(null, h.coordinator.performSelfUpdate(conversationId))
        val pageCount = h.directory.requestedCursors.size
        assertEquals(MlsRejectedCommitRecoveryResult.DivergentAfterApply(false, pending = true), h.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId))
        assertEquals(pageCount, h.directory.requestedCursors.size)
        assertEquals(1, verdicts.writes)
        assertEquals(6L, h.native.currentEpoch)
        assertEquals(2, h.native.groupCommitAttempts)
        assertEquals(0, h.native.discardGroupCalls)
    }

    @Test
    fun freshRecoveryMatchingEchoDoesNotReportFork() = runTest {
        val rejected = commitEvent(sequence = 7L, epoch = 6L, claimedPriorEpoch = 5L)
        val verdicts = RefusingVerdictStore()
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            nativeOutcomes = listOf(MlsNativeGroupCommitOutcome.Rejected),
            suspicions = verdicts,
            echoMode = EchoMode.Matching,
        ) { epoch, sequence ->
            if (epoch == 5L && sequence < rejected.commitSeq) listOf(rejected) else emptyList()
        }
        assertEquals(MlsRejectedCommitRecoveryResult.Recovered, h.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId))
        assertEquals(0, verdicts.writes)
        assertTrue(h.native.echoVerificationCalls > 0)
        assertEquals(6L, h.native.currentEpoch)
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

    @Test
    fun pendingCommitDivergenceStopsPreparationEvenWhenBothIncidentAndVerdictWritesFail() = runTest {
        val verdicts = RefusingVerdictStore()
        val incidents = ThrowingIncidentStore()
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            suspicions = verdicts,
            schedules = incidents,
            echoMode = EchoMode.Divergent,
            failFirstGroupCommit = true,
        ) { _, _ -> emptyList() }
        assertEquals(null, h.coordinator.performSelfUpdate(conversationId))
        assertEquals(1, h.native.groupCommitAttempts)
        assertEquals(5L, h.native.currentEpoch)
        assertEquals(null, h.coordinator.ensureConversation(conversationId))
        assertEquals(6L, h.native.currentEpoch) // accepted Commit was not discarded
        assertEquals(2, h.native.groupCommitAttempts)
        assertEquals(1, incidents.writes)
        assertEquals(1, verdicts.writes)
        assertEquals(0, h.directory.directoryReads) // stopped in this invocation
        assertEquals(0, h.native.discardGroupCalls)
        // This coordinator remembers the observed fork even when both writes failed. The memory
        // barrier is process-local; it cannot guarantee protection after restart.
        assertEquals(null, h.coordinator.ensureConversation(conversationId))
        assertEquals(0, h.directory.directoryReads)
        assertEquals(2, h.native.groupCommitAttempts)
    }

    @Test
    fun pendingCommitMatchingEchoDoesNotTriggerTheDivergenceStop() = runTest {
        val verdicts = RefusingVerdictStore()
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            suspicions = verdicts,
            echoMode = EchoMode.Matching,
            failFirstGroupCommit = true,
        ) { _, _ -> emptyList() }
        assertEquals(null, h.coordinator.performSelfUpdate(conversationId))
        assertEquals(null, h.coordinator.ensureConversation(conversationId)) // fake directory refuses
        assertEquals(6L, h.native.currentEpoch)
        assertEquals(1, h.directory.directoryReads)
        assertEquals(0, verdicts.writes)
        assertEquals(2, h.native.groupCommitAttempts)
    }

    @Test
    fun cancellationDuringPendingCommitEchoClearsAcceptedReceipt() = runTest {
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            echoMode = EchoMode.Cancel,
            failFirstGroupCommit = true,
        ) { _, _ -> emptyList() }
        assertEquals(null, h.coordinator.performSelfUpdate(conversationId))
        assertFailsWith<CancellationException> { h.coordinator.ensureConversation(conversationId) }
        assertEquals(6L, h.native.currentEpoch)
        assertEquals(null, h.coordinator.ensureConversation(conversationId))
        assertEquals(1, h.directory.directoryReads)
        assertEquals(2, h.native.groupCommitAttempts)
        assertEquals(0, h.native.discardGroupCalls)
    }

    @Test
    fun cancellationDuringMembershipPendingEchoDoesNotRecommitAppliedReceipt() = runTest {
        for (recoverRejected in listOf(false, true)) {
            val h = harness(
                dispatcher = UnconfinedTestDispatcher(testScheduler),
                heldEpoch = MlsNativeGroupEpoch.Present(5L),
                echoMode = EchoMode.Cancel,
                failFirstGroupCommit = true,
            ) { _, _ -> emptyList() }
            assertEquals(null, h.coordinator.performSelfUpdate(conversationId)) // accepted, first flush fails
            assertEquals(1, h.native.groupCommitAttempts)
            assertFailsWith<CancellationException> {
                if (recoverRejected) {
                    h.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId)
                } else {
                    h.coordinator.performSelfUpdate(conversationId)
                }
            }
            assertEquals(6L, h.native.currentEpoch) // the pending Commit was already applied
            assertEquals(2, h.native.groupCommitAttempts)
            assertEquals(0, h.native.discardGroupCalls)
            assertEquals(null, h.coordinator.ensureConversation(conversationId)) // fake directory refuses
            assertEquals(1, h.directory.directoryReads)
            assertEquals(2, h.native.groupCommitAttempts) // accepted receipt was cleared, not replayed
        }
    }

    @Test
    fun cancelledIdentityReadPropagatesBeforeLifecycleSideEffects() = runTest {
        val identity = object : DeviceIdentity {
            override fun deviceInfo(): LocalDeviceInfo = throw CancellationException("identity cancelled")
        }
        val acks = FakeAcknowledgementQueue(emptyList())
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            identity = identity,
            acknowledgements = acks,
        ) { _, _ -> emptyList() }
        assertFailsWith<CancellationException> { h.coordinator.ensureConversation(conversationId) }
        assertFailsWith<CancellationException> { h.coordinator.performSelfUpdate(conversationId) }
        assertFailsWith<CancellationException> { h.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId) }
        assertFailsWith<CancellationException> { h.coordinator.synchronizeAcceptedEvents(conversationId) }
        assertFailsWith<CancellationException> { h.coordinator.snapshot(conversationId) }
        assertEquals(0, acks.pendingCalls)
        assertEquals(0, h.directory.directoryReads)
        assertEquals(0, h.native.groupCommitAttempts)
        assertEquals(0, h.native.epochReads)
    }

    @Test
    fun identityFailureStillRefusesWithoutLifecycleSideEffects() = runTest {
        val identity = object : DeviceIdentity {
            override fun deviceInfo(): LocalDeviceInfo = error("identity unavailable")
        }
        val acks = FakeAcknowledgementQueue(emptyList())
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            identity = identity,
            acknowledgements = acks,
        ) { _, _ -> emptyList() }
        assertEquals(null, h.coordinator.ensureConversation(conversationId))
        assertEquals(null, h.coordinator.performSelfUpdate(conversationId))
        assertEquals(MlsRejectedCommitRecoveryResult.Refused, h.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId))
        assertFalse(h.coordinator.synchronizeAcceptedEvents(conversationId))
        assertEquals(null, h.coordinator.snapshot(conversationId))
        assertEquals(0, acks.pendingCalls)
        assertEquals(0, h.native.groupCommitAttempts)
    }

    @Test
    fun selfUpdateStopsAfterPendingEchoDivergenceEvenWhenVerdictWriteFails() = runTest {
        val verdicts = RefusingVerdictStore()
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            suspicions = verdicts,
            echoMode = EchoMode.Divergent,
            failFirstGroupCommit = true,
        ) { _, _ -> emptyList() }
        assertEquals(null, h.coordinator.performSelfUpdate(conversationId))
        val receipt = h.directory.lastAcceptedReceipt
        val cursors = h.directory.requestedCursors.size
        val ensureCalls = h.native.ensureGroupCalls
        assertEquals(null, h.coordinator.performSelfUpdate(conversationId))
        assertEquals(6L, h.native.currentEpoch)
        assertEquals(2, h.native.groupCommitAttempts)
        assertEquals(0, h.native.discardGroupCalls)
        assertEquals(1, verdicts.writes)
        assertEquals(receipt, h.directory.lastAcceptedReceipt) // no new DS acceptance
        assertEquals(cursors, h.directory.requestedCursors.size) // no further catch-up
        assertEquals(ensureCalls, h.native.ensureGroupCalls)
        assertEquals(null, h.coordinator.ensureConversation(conversationId))
        assertEquals(2, h.native.groupCommitAttempts) // applied pending receipt was cleared
    }

    @Test
    fun freshSelfUpdateDivergenceReportsAppliedButIsNotBooleanSuccess() = runTest {
        val h = harness(dispatcher = UnconfinedTestDispatcher(testScheduler), heldEpoch = MlsNativeGroupEpoch.Present(5),
            suspicions = RefusingVerdictStore(), echoMode = EchoMode.Divergent) { _, _ -> emptyList() }
        assertEquals(MlsSelfUpdateProposalResult.DivergentAfterApply(true), h.coordinator.proposeSelfUpdate(conversationId))
        assertEquals(6L, h.native.currentEpoch)
        assertEquals(1, h.native.groupCommitAttempts)
        assertEquals(0, h.native.discardGroupCalls)
        assertEquals(MlsSelfUpdateProposalResult.Refused, h.coordinator.proposeSelfUpdate(conversationId))

        val boolPath = harness(dispatcher = UnconfinedTestDispatcher(testScheduler), heldEpoch = MlsNativeGroupEpoch.Present(5),
            suspicions = RefusingVerdictStore(), echoMode = EchoMode.Divergent) { _, _ -> emptyList() }
        assertFalse(boolPath.coordinator.selfUpdateConversation(conversationId))
        assertEquals(6L, boolPath.native.currentEpoch)
    }

    @Test
    fun pendingSelfUpdateDivergenceAccountsAppliedUpdateButMembershipDoesNot() = runTest {
        val update = harness(dispatcher = UnconfinedTestDispatcher(testScheduler), heldEpoch = MlsNativeGroupEpoch.Present(5),
            suspicions = RefusingVerdictStore(), echoMode = EchoMode.Divergent, failFirstGroupCommit = true) { _, _ -> emptyList() }
        assertEquals(MlsSelfUpdateProposalResult.Refused, update.coordinator.proposeSelfUpdate(conversationId))
        assertEquals(MlsSelfUpdateProposalResult.DivergentAfterApply(true, pending = true), update.coordinator.proposeSelfUpdate(conversationId))
        assertEquals(6L, update.native.currentEpoch)
        assertEquals(2, update.native.groupCommitAttempts)
        assertEquals(0, update.native.discardGroupCalls)

        val membership = harness(dispatcher = UnconfinedTestDispatcher(testScheduler), heldEpoch = MlsNativeGroupEpoch.Present(5),
            suspicions = RefusingVerdictStore(), echoMode = EchoMode.Divergent, failFirstGroupCommit = true,
            freshMembershipCommit = true) { _, _ -> emptyList() }
        assertEquals(null, membership.coordinator.ensureConversation(conversationId))
        assertEquals(MlsSelfUpdateProposalResult.DivergentAfterApply(false, pending = true), membership.coordinator.proposeSelfUpdate(conversationId))
        assertEquals(6L, membership.native.currentEpoch)
        assertEquals(2, membership.native.groupCommitAttempts)
        assertEquals(0, membership.native.discardGroupCalls)
    }

    @Test
    fun pendingRecoveryAppliedButLaterCatchUpFailsDoesNotStartAnotherReplacement() = runTest {
        val first = commitEvent(sequence = 7, epoch = 6, claimedPriorEpoch = 5)
        val later = commitEvent(sequence = 9, epoch = 7, claimedPriorEpoch = 6)
        val h = harness(dispatcher = UnconfinedTestDispatcher(testScheduler), heldEpoch = MlsNativeGroupEpoch.Present(5),
            nativeOutcomes = listOf(MlsNativeGroupCommitOutcome.Rejected, MlsNativeGroupCommitOutcome.Rejected),
            failFirstGroupCommit = true) { epoch, sequence ->
            when {
                epoch == 5L && sequence < first.commitSeq -> listOf(first)
                epoch == 6L && sequence < later.commitSeq -> listOf(later)
                else -> emptyList()
            }
        }
        assertEquals(MlsRejectedCommitRecoveryResult.Refused, h.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId))
        assertEquals(MlsRejectedCommitRecoveryResult.PendingRecoveryUnresolved, h.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId))
        assertEquals(1, h.directory.acceptCalls)
        assertEquals(6L, h.native.currentEpoch)
        assertEquals(2, h.native.groupCommitAttempts)
        assertEquals(0, h.native.discardGroupCalls)
    }

    @Test
    fun pendingRecoveryFlushedBySelfUpdateReportsAppliedReplacementOnDivergence() = runTest {
        val rejected = commitEvent(sequence = 7, epoch = 6, claimedPriorEpoch = 5)
        val h = harness(dispatcher = UnconfinedTestDispatcher(testScheduler), heldEpoch = MlsNativeGroupEpoch.Present(5),
            nativeOutcomes = listOf(MlsNativeGroupCommitOutcome.Rejected), suspicions = RefusingVerdictStore(),
            echoMode = EchoMode.Divergent, failFirstGroupCommit = true) { epoch, sequence ->
            if (epoch == 5L && sequence < rejected.commitSeq) listOf(rejected) else emptyList()
        }
        assertEquals(MlsRejectedCommitRecoveryResult.Refused, h.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId))
        val pages = h.directory.requestedCursors.size
        assertEquals(MlsSelfUpdateProposalResult.DivergentAfterApply(true, pending = true), h.coordinator.proposeSelfUpdate(conversationId))
        assertEquals(pages, h.directory.requestedCursors.size)
        assertEquals(6L, h.native.currentEpoch)
        assertEquals(2, h.native.groupCommitAttempts)
        assertEquals(0, h.native.discardGroupCalls)
    }

    @Test
    fun selfUpdateContinuesAfterMatchingPendingEcho() = runTest {
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            echoMode = EchoMode.Matching,
            failFirstGroupCommit = true,
        ) { _, _ -> emptyList() }
        assertEquals(null, h.coordinator.performSelfUpdate(conversationId))
        val result = assertNotNull(h.coordinator.performSelfUpdate(conversationId))
        assertEquals(7L, result.epoch) // pending update and then the requested new update
        assertEquals(3, h.native.groupCommitAttempts)
        assertEquals(0, h.native.discardGroupCalls)
    }

    @Test
    fun freshMembershipOperationsPropagateEchoCancellationWithoutDiscard() = runTest {
        val proposal = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            echoMode = EchoMode.Cancel,
        ) { _, _ -> emptyList() }
        assertFailsWith<CancellationException> { proposal.coordinator.performSelfUpdate(conversationId) }
        assertEquals(6L, proposal.native.currentEpoch)
        assertEquals(1, proposal.native.groupCommitAttempts)
        assertEquals(0, proposal.native.discardGroupCalls)

        val rejected = commitEvent(sequence = 7L, epoch = 6L, claimedPriorEpoch = 5L)
        val recovery = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            nativeOutcomes = listOf(MlsNativeGroupCommitOutcome.Rejected),
            echoMode = EchoMode.Cancel,
        ) { epoch, sequence ->
            if (epoch == 5L && sequence < rejected.commitSeq) listOf(rejected) else emptyList()
        }
        assertFailsWith<CancellationException> { recovery.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId) }
        assertEquals(6L, recovery.native.currentEpoch)
        assertEquals(1, recovery.native.groupCommitAttempts)
        assertEquals(0, recovery.native.discardGroupCalls)
    }

    @Test
    fun actualRecoveryPendingFlushCanCompleteAndReportRecovered() = runTest {
        val rejected = commitEvent(sequence = 7L, epoch = 6L, claimedPriorEpoch = 5L)
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            nativeOutcomes = listOf(MlsNativeGroupCommitOutcome.Rejected),
            failFirstGroupCommit = true,
        ) { epoch, sequence ->
            if (epoch == 5L && sequence < rejected.commitSeq) listOf(rejected) else emptyList()
        }
        assertEquals(MlsRejectedCommitRecoveryResult.Refused, h.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId))
        assertEquals(5L, h.native.currentEpoch)
        assertEquals(MlsRejectedCommitRecoveryResult.RecoveredPending, h.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId))
        assertEquals(6L, h.native.currentEpoch)
        assertEquals(2, h.native.groupCommitAttempts)
        assertEquals(0, h.native.discardGroupCalls)
    }

    @Test
    fun cancellationAfterActualRecoveryPendingFlushDoesNotReplayTheReceipt() = runTest {
        val rejected = commitEvent(sequence = 7L, epoch = 6L, claimedPriorEpoch = 5L)
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            nativeOutcomes = listOf(MlsNativeGroupCommitOutcome.Rejected),
            echoMode = EchoMode.Cancel,
            failFirstGroupCommit = true,
        ) { epoch, sequence ->
            if (epoch == 5L && sequence < rejected.commitSeq) listOf(rejected) else emptyList()
        }
        assertEquals(MlsRejectedCommitRecoveryResult.Refused, h.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId))
        assertFailsWith<CancellationException> { h.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId) }
        assertEquals(6L, h.native.currentEpoch)
        assertEquals(2, h.native.groupCommitAttempts)
        assertEquals(null, h.coordinator.ensureConversation(conversationId))
        assertEquals(2, h.native.groupCommitAttempts)
        assertEquals(0, h.native.discardGroupCalls)
    }

    @Test
    fun selfUpdateAndRejectedCommitRecoveryRefuseKnownOrUnreadableVerdictBeforeSideEffects() = runTest {
        val suspected = InMemoryMlsForkSuspicionStore()
        val suspicion = MlsForkSuspicion(conversationId, 5, setOf(senderAccountId to senderDeviceId))
        assertTrue(suspected.record(myDeviceId, suspicion))
        val unavailable = object : MlsForkSuspicionStore {
            override suspend fun read(deviceId: String, conversationId: String) = MlsForkSuspicionRead.Unavailable
            override suspend fun suspicions(deviceId: String): List<MlsForkSuspicion>? = null
            override suspend fun record(deviceId: String, suspicion: MlsForkSuspicion) = false
        }
        val throwing = object : MlsForkSuspicionStore {
            override suspend fun read(deviceId: String, conversationId: String): MlsForkSuspicionRead = error("unreadable")
            override suspend fun suspicions(deviceId: String): List<MlsForkSuspicion>? = null
            override suspend fun record(deviceId: String, suspicion: MlsForkSuspicion) = false
        }
        for (store in listOf(suspected, unavailable, throwing)) {
            val acknowledgements = FakeAcknowledgementQueue(emptyList())
            val h = harness(
                dispatcher = UnconfinedTestDispatcher(testScheduler),
                heldEpoch = MlsNativeGroupEpoch.Present(5L),
                acknowledgements = acknowledgements,
                suspicions = store,
            ) { _, _ -> emptyList() }
            repeat(2) {
                assertEquals(null, h.coordinator.performSelfUpdate(conversationId))
                assertEquals(MlsRejectedCommitRecoveryResult.Refused, h.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId))
            }
            assertEquals(0, acknowledgements.pendingCalls)
            assertEquals(0, h.directory.directoryReads)
            assertTrue(h.directory.requestedCursors.isEmpty())
            assertEquals(0, h.native.epochReads)
            assertEquals(0, h.native.groupCommitAttempts)
            assertEquals(0, h.native.discardGroupCalls)
        }
        assertEquals(suspicion, (suspected.read(myDeviceId, conversationId) as MlsForkSuspicionRead.Suspected).suspicion)

        val another = InMemoryMlsForkSuspicionStore()
        assertTrue(another.record(myDeviceId, suspicion.copy(conversationId = "other-conversation")))
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            suspicions = another,
        ) { _, _ -> emptyList() }
        assertEquals(MlsRejectedCommitRecoveryResult.NoRejectedCommit, h.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId))
        assertNotNull(h.coordinator.performSelfUpdate(conversationId))
        assertEquals(1, h.native.groupCommitAttempts)
    }

    @Test
    fun cancellationOfMembershipVerdictReadPropagatesAndKnownVerdictRetainsAcceptedPending() = runTest {
        val cancelling = object : MlsForkSuspicionStore {
            override suspend fun read(deviceId: String, conversationId: String): MlsForkSuspicionRead =
                throw CancellationException("cancelled during verdict read")
            override suspend fun suspicions(deviceId: String): List<MlsForkSuspicion>? = null
            override suspend fun record(deviceId: String, suspicion: MlsForkSuspicion) = false
        }
        val acknowledgements = FakeAcknowledgementQueue(emptyList())
        val cancelled = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            acknowledgements = acknowledgements,
            suspicions = cancelling,
        ) { _, _ -> emptyList() }
        assertFailsWith<CancellationException> { cancelled.coordinator.performSelfUpdate(conversationId) }
        assertFailsWith<CancellationException> { cancelled.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId) }
        assertEquals(0, acknowledgements.pendingCalls)
        assertTrue(cancelled.directory.requestedCursors.isEmpty())
        assertEquals(0, cancelled.native.groupCommitAttempts)

        val store = InMemoryMlsForkSuspicionStore()
        val pending = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            suspicions = store,
            failFirstGroupCommit = true,
        ) { _, _ -> emptyList() }
        assertEquals(null, pending.coordinator.performSelfUpdate(conversationId)) // DS accepted; first native flush fails
        assertEquals(1, pending.native.groupCommitAttempts)
        assertTrue(store.record(myDeviceId, MlsForkSuspicion(conversationId, 5, setOf(senderAccountId to senderDeviceId))))
        val pagesBefore = pending.directory.requestedCursors.size
        assertEquals(null, pending.coordinator.performSelfUpdate(conversationId))
        assertEquals(MlsRejectedCommitRecoveryResult.Refused, pending.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId))
        assertEquals(pagesBefore, pending.directory.requestedCursors.size)
        assertEquals(1, pending.native.groupCommitAttempts)
        assertEquals(0, pending.native.discardGroupCalls)
        // Test-only in-memory resolution: no production recovery success is implied. Prove the
        // blocked receipt was retained and gets flushed, rather than discarded or forgotten.
        assertTrue(store.resolve(myDeviceId, conversationId))
        assertEquals(null, pending.coordinator.ensureConversation(conversationId)) // fake directory refuses after flush
        assertEquals(2, pending.native.groupCommitAttempts)
        assertEquals(6L, pending.native.currentEpoch)
        assertEquals(0, pending.native.discardGroupCalls)
    }

    @Test
    fun freshCommitDivergenceStopsBeforeOutgoingCheckpointEvenIfVerdictWriteFails() = runTest {
        val verdicts = RefusingVerdictStore()
        val incidents = ThrowingIncidentStore()
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            suspicions = verdicts,
            schedules = incidents,
            echoMode = EchoMode.Divergent,
            freshMembershipCommit = true,
        ) { _, _ -> emptyList() }

        assertEquals(null, h.coordinator.ensureConversation(conversationId))
        assertEquals(6L, h.directory.lastAcceptedReceipt?.epoch)
        assertEquals(6L, h.native.currentEpoch)
        assertEquals(1, h.native.groupCommitAttempts)
        assertEquals(1, h.native.ensureGroupCalls) // no second call to resolve the outgoing checkpoint
        assertEquals(1, incidents.writes)
        assertEquals(1, verdicts.writes)
        assertEquals(2, h.native.echoVerificationCalls)
        assertEquals(0, h.native.discardGroupCalls)
    }

    @Test
    fun freshCommitMatchingEchoReachesOutgoingCheckpoint() = runTest {
        val verdicts = RefusingVerdictStore()
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            suspicions = verdicts,
            echoMode = EchoMode.Matching,
            freshMembershipCommit = true,
        ) { _, _ -> emptyList() }

        // The fake intentionally returns a malformed leaf projection at the checkpoint. This
        // proves the non-divergent path reached checkpoint resolution, not end-to-end send success.
        assertEquals(null, h.coordinator.ensureConversation(conversationId))
        assertEquals(6L, h.native.currentEpoch)
        assertEquals(1, h.native.groupCommitAttempts)
        assertEquals(2, h.native.ensureGroupCalls)
        assertEquals(2, h.native.echoVerificationCalls)
        assertEquals(0, verdicts.writes)
        assertEquals(0, h.native.discardGroupCalls)
    }

    @Test
    fun matchingEchoDoesNotErasePriorWarningAfterVerdictWriteFailureAndRecreation() = runTest {
        val incidents = ProtectedMlsSelfUpdateCadenceStore(FakeVerdictVault(), ownerId = { accountId })
        assertTrue(incidents.recordForkIncident(myDeviceId, conversationId, 5, 1, 100))
        // Simulates another coordinator after an earlier verdict write failed: None is not a clean bill of health.
        val h = harness(dispatcher = UnconfinedTestDispatcher(testScheduler), heldEpoch = MlsNativeGroupEpoch.Present(5),
            suspicions = RefusingVerdictStore(), schedules = object : MlsSelfUpdateCadenceStore by incidents {
                override suspend fun forkIncidents(deviceId: String): List<com.metoly.metochat.core.domain.device.MlsForkIncident>? = null
            }, echoMode = EchoMode.Matching, freshMembershipCommit = true) { _, _ -> emptyList() }
        assertEquals(null, h.coordinator.ensureConversation(conversationId)) // fake checkpoint is malformed
        assertEquals(2, h.native.echoVerificationCalls)
        assertEquals(1, incidents.forkIncidents(myDeviceId)?.size)
        assertEquals(5L, incidents.forkIncidents(myDeviceId)?.single()?.epoch)
    }

    @Test
    fun persistedIncidentBlocksAfterCoordinatorRecreationWhenVerdictWriteFailed() = runTest {
        val vault = FakeVerdictVault()
        val incidents = ProtectedMlsSelfUpdateCadenceStore(vault, ownerId = { accountId })
        val verdicts = RefusingVerdictStore()
        val first = harness(dispatcher = UnconfinedTestDispatcher(testScheduler), heldEpoch = MlsNativeGroupEpoch.Present(5),
            suspicions = verdicts, schedules = incidents, echoMode = EchoMode.Divergent, freshMembershipCommit = true) { _, _ -> emptyList() }
        assertEquals(null, first.coordinator.ensureConversation(conversationId))
        assertEquals(1, verdicts.writes)
        assertEquals(1, incidents.forkIncidents(myDeviceId)?.size)

        val reopened = ProtectedMlsSelfUpdateCadenceStore(vault, ownerId = { accountId })
        val second = harness(dispatcher = UnconfinedTestDispatcher(testScheduler), heldEpoch = MlsNativeGroupEpoch.Present(6),
            suspicions = verdicts, schedules = reopened) { _, _ -> emptyList() }
        assertFalse(second.coordinator.maySubmitPreparedMessage(conversationId, accountId, myDeviceId))
        assertEquals(null, second.coordinator.ensureConversation(conversationId))
        assertEquals(MlsSelfUpdateProposalResult.Refused, second.coordinator.proposeSelfUpdate(conversationId))
        assertEquals(MlsRejectedCommitRecoveryResult.Refused, second.coordinator.recoverRejectedCommitAfterUserConfirmation(conversationId))
        assertFalse(second.coordinator.validateCommittedLeafSet(conversationId, byteArrayOf(1), MlsCommittedLeafSetCheckpoint(6, emptyList()), 6))
        assertFalse(second.coordinator.synchronizeAcceptedEvents(conversationId))
        assertFalse(second.coordinator.joinAcceptedEvent(conversationId, commitEvent(2, 7, 6)))
        assertTrue(second.coordinator.maySubmitPreparedMessage("other", accountId, myDeviceId))
        assertEquals(0, second.native.epochReads)
        assertEquals(0, second.native.commitAttempts)
        assertTrue(second.directory.requestedCursors.isEmpty())
    }

    @Test
    fun incidentReadCancellationPropagatesButMissingOrThrowingListCannotProveClean() = runTest {
        val throwing = object : MlsSelfUpdateCadenceStore by UnavailableMlsSelfUpdateCadenceStore {
            override suspend fun forkIncidents(deviceId: String): List<com.metoly.metochat.core.domain.device.MlsForkIncident>? = error("unreadable incidents")
        }
        val cancelling = object : MlsSelfUpdateCadenceStore by UnavailableMlsSelfUpdateCadenceStore {
            override suspend fun forkIncidents(deviceId: String): List<com.metoly.metochat.core.domain.device.MlsForkIncident>? = throw CancellationException("incident read cancelled")
        }
        for (store in listOf(UnavailableMlsSelfUpdateCadenceStore, throwing)) {
            val h = harness(dispatcher = UnconfinedTestDispatcher(testScheduler), schedules = store) { _, _ -> emptyList() }
            // Existing verdict preflight permits this case; no conclusion about consistency follows.
            assertTrue(h.coordinator.maySubmitPreparedMessage(conversationId, accountId, myDeviceId))
        }
        val h = harness(dispatcher = UnconfinedTestDispatcher(testScheduler), schedules = cancelling) { _, _ -> emptyList() }
        assertFailsWith<CancellationException> { h.coordinator.maySubmitPreparedMessage(conversationId, accountId, myDeviceId) }
    }

    @Test
    fun cancellationDuringFreshCommitEchoDoesNotDiscardAcceptedCommit() = runTest {
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            echoMode = EchoMode.Cancel,
            freshMembershipCommit = true,
        ) { _, _ -> emptyList() }

        assertFailsWith<CancellationException> { h.coordinator.ensureConversation(conversationId) }
        assertEquals(6L, h.directory.lastAcceptedReceipt?.epoch)
        assertEquals(6L, h.native.currentEpoch)
        assertEquals(1, h.native.groupCommitAttempts)
        assertEquals(1, h.native.ensureGroupCalls)
        assertEquals(0, h.native.discardGroupCalls)
    }

    @Test
    fun clockFailureOrInvalidTimeDoesNotHideFreshCommitDivergence() = runTest {
        val clocks: List<() -> Long> = listOf({ error("clock unavailable") }, { -1L })
        for (clock in clocks) {
            val verdicts = InMemoryMlsForkSuspicionStore()
            val incidents = ThrowingIncidentStore()
            val h = harness(
                dispatcher = UnconfinedTestDispatcher(testScheduler),
                heldEpoch = MlsNativeGroupEpoch.Present(5L),
                suspicions = verdicts,
                schedules = incidents,
                echoMode = EchoMode.Divergent,
                freshMembershipCommit = true,
                nowMillis = clock,
            ) { _, _ -> emptyList() }

            assertEquals(null, h.coordinator.ensureConversation(conversationId))
            assertEquals(6L, h.native.currentEpoch)
            assertEquals(2, h.native.echoVerificationCalls)
            assertEquals(0, incidents.writes) // no invented incident timestamp
            assertEquals(0, incidents.resolves)
            assertEquals(
                MlsForkSuspicion(conversationId, 6L, setOf(senderAccountId to senderDeviceId)),
                (verdicts.read(myDeviceId, conversationId) as MlsForkSuspicionRead.Suspected).suspicion,
            )
            assertEquals(1, h.native.ensureGroupCalls) // divergent comparison stops this preparation
            assertEquals(0, h.native.discardGroupCalls)
            assertEquals(null, h.coordinator.ensureConversation(conversationId)) // verdict stops the next one
            assertEquals(1, h.native.groupCommitAttempts)
            assertEquals(1, h.directory.directoryReads)
        }
    }

    @Test
    fun clockFailureWithMatchingEchoDoesNotResolveIncidentsOrRefuseAsDivergent() = runTest {
        val incidents = ThrowingIncidentStore()
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            schedules = incidents,
            echoMode = EchoMode.Matching,
            freshMembershipCommit = true,
            nowMillis = { error("clock unavailable") },
        ) { _, _ -> emptyList() }

        assertEquals(null, h.coordinator.ensureConversation(conversationId)) // malformed fake checkpoint
        assertEquals(2, h.native.echoVerificationCalls)
        assertEquals(2, h.native.ensureGroupCalls) // matching comparison reaches checkpoint resolution
        assertEquals(0, incidents.writes)
        assertEquals(0, incidents.resolves)
        assertEquals(0, h.native.discardGroupCalls)
    }

    @Test
    fun clockCancellationPropagatesAfterAcceptedCommit() = runTest {
        val incidents = ThrowingIncidentStore()
        val verdicts = RefusingVerdictStore()
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(5L),
            schedules = incidents,
            suspicions = verdicts,
            echoMode = EchoMode.Divergent,
            freshMembershipCommit = true,
            nowMillis = { throw CancellationException("cancelled clock") },
        ) { _, _ -> emptyList() }

        assertFailsWith<CancellationException> { h.coordinator.ensureConversation(conversationId) }
        assertEquals(6L, h.native.currentEpoch)
        assertEquals(1, h.native.groupCommitAttempts)
        assertEquals(0, h.native.discardGroupCalls)
        assertEquals(0, incidents.writes)
        assertEquals(0, verdicts.writes)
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
        private val echoMode: EchoMode,
        private val localAccount: String,
        private val localDevice: String,
        private val peerAccount: String,
        private val peerDevice: String,
        private val freshMembershipCommit: Boolean,
        private val acceptMode: AcceptMode,
    ) : MlsDeviceDirectorySource {
        var acceptCalls = 0
            private set
        val requestedCursors = mutableListOf<Pair<Long, Long>>()
        var directoryReads = 0
            private set
        var selfUpdateWelcome: String? = null
        var selfUpdateKeyPackages: List<String>? = null
        var acceptedSupersedesSeq: Long? = null
        var lastAcceptedReceipt: MlsGroupCommitReceipt? = null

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
            acceptCalls++
            selfUpdateWelcome = welcome
            selfUpdateKeyPackages = keyPackages
            acceptedSupersedesSeq = supersedesSeq
            val receipt = MlsGroupCommitReceipt(
                receiptId = "self-update-receipt",
                groupId = groupId,
                epoch = epoch,
                commitSeq = (supersedesSeq ?: 0L) + 1L,
                claimedPriorEpoch = claimedPriorEpoch,
                supersedesSeq = supersedesSeq,
                commitHash = commitHash,
                acceptedAt = "2026-11-17T00:00:00Z",
            ).also { lastAcceptedReceipt = it }
            return when (acceptMode) {
                AcceptMode.Valid -> AppResult.Success(receipt)
                AcceptMode.Failure -> AppResult.Failure("response lost after acceptance")
                AcceptMode.Mismatch -> AppResult.Success(receipt.copy(commitHash = "ff".repeat(32)))
                AcceptMode.BlankReceipt -> AppResult.Success(receipt.copy(receiptId = ""))
                AcceptMode.Cancel -> throw CancellationException("response lost after acceptance")
                AcceptMode.Throw -> error("response lost after acceptance")
            }
        }

        override suspend fun publishGroupStateEcho(
            conversationId: String, groupId: String, deviceId: String, epoch: Long,
            commitSequence: Long, commitHash: String, serializedEcho: String,
        ): AppResult<Unit, String> {
            if (echoMode == EchoMode.Cancel) throw CancellationException("echo cancelled")
            return AppResult.Success(Unit)
        }

        override suspend fun loadConversationDevices(conversationId: String): AppResult<List<MlsConversationDeviceEntry>, String> =
            AppResult.Success(listOf(localAccount to localDevice, peerAccount to peerDevice).map { (account, device) ->
                MlsConversationDeviceEntry(account, device, 1, DeviceBindingFormat.SUPPORTED_CIPHERSUITES.single(), TEST_ECHO_PIN, DeviceLifecycle.Active)
            })

        override suspend fun loadGroupStateEchoes(conversationId: String, groupId: String): AppResult<List<MlsGroupStateEchoEntry>, String> {
            val peerFingerprint = if (echoMode == EchoMode.Divergent) 7 else 6
            val epoch = lastAcceptedReceipt?.epoch ?: 6L
            val sequence = lastAcceptedReceipt?.commitSeq ?: 1L
            val peerFrame = testEchoFrame(Base64.Default.decode(groupIdText), peerAccount, peerDevice, epoch, sequence, ByteArray(32) { 0xab.toByte() }, peerFingerprint)
            return AppResult.Success(listOf(MlsGroupStateEchoEntry(peerAccount, peerDevice, 1, TEST_ECHO_PIN, epoch, sequence, "ab".repeat(32), Base64.Default.encode(peerFrame), "2026-11-17T00:00:00Z")))
        }

        override suspend fun loadDirectory(accountId: String): AppResult<List<DeviceDirectoryEntry>, String> {
            directoryReads++
            return if (freshMembershipCommit) {
                AppResult.Success(listOf(DeviceDirectoryEntry(DeviceBinding(localDevice, TEST_ECHO_PIN), DeviceLifecycle.Active)))
            } else {
                AppResult.Failure("not read by catch-up")
            }
        }

        override suspend fun acknowledgeGroupCommit(
            receiptId: String, groupId: String, epoch: Long, commitHash: String, deviceId: String,
        ): AppResult<Unit, String> = AppResult.Success(Unit)

        override suspend fun requestChallenge(deviceId: String): AppResult<String, String> = AppResult.Success("challenge")

        override suspend fun publishKeyPackageAttempt(
            deviceId: String, keyVersion: Int, ciphersuite: String, keyPackage: String,
        ): MlsRpcAttempt = MlsRpcAttempt.Accepted

        override suspend fun loadKeyPackages(conversationId: String): AppResult<List<MlsKeyPackageEntry>, String> =
            AppResult.Success(if (freshMembershipCommit) List(10) {
                MlsKeyPackageEntry(localAccount, localDevice, 1, DeviceBindingFormat.SUPPORTED_CIPHERSUITES.single(), "AQ==")
            } else emptyList())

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
        private val echoMode: EchoMode,
        private val failFirstGroupCommit: Boolean,
        private val freshMembershipCommit: Boolean,
        private val commitMode: CommitMode,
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
        var discardGroupCalls: Int = 0
            private set
        var ensureGroupCalls: Int = 0
            private set
        var echoVerificationCalls: Int = 0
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
            accountId: String, deviceId: String, groupId: ByteArray, acceptedEpoch: Long,
            commitSequence: Long, acceptedCommitHash: ByteArray,
        ): ByteArray? = if (echoMode == EchoMode.Off) null else
            testEchoFrame(groupId, accountId, deviceId, acceptedEpoch, commitSequence, acceptedCommitHash, 6)

        override suspend fun verifyGroupStateEcho(
            groupId: ByteArray, accountId: String, deviceId: String, epoch: Long, commitSequence: Long,
            commitHash: ByteArray, epochAuthenticatorFingerprint: ByteArray,
            trustedSigningKeyFingerprint: String, serializedEcho: ByteArray,
        ): Boolean {
            echoVerificationCalls++
            return true // fake signature verification, not cryptographic validation
        }

        override suspend fun provisionDevice(
            accountId: String, deviceId: String, keyVersion: Long, challenge: String,
        ): MlsNativeDeviceProvisioning? = if (!freshMembershipCommit) null else MlsNativeDeviceProvisioning(
            publicKey = byteArrayOf(1), fingerprint = TEST_ECHO_PIN.encodeToByteArray(),
            binding = byteArrayOf(1), bindingSignature = byteArrayOf(1),
            proofSignature = byteArrayOf(1), keyPackage = byteArrayOf(1),
        )

        override suspend fun ensureGroup(
            accountId: String,
            deviceId: String,
            groupId: ByteArray,
            memberKeyPackages: List<ByteArray>,
        ): MlsNativeGroupLifecycle {
            ensureGroupCalls++
            if (freshMembershipCommit && currentEpoch == 5L) {
                return MlsNativeGroupLifecycle(
                    kind = MlsNativeGroupLifecycle.Kind.CreatedOrChanged,
                    epoch = 6L,
                    operationId = "pending-membership",
                    commit = "membership-commit".encodeToByteArray(),
                    commitHash = selfUpdateHash,
                    welcomes = listOf(byteArrayOf(1)),
                    committedLeafSet = byteArrayOf(1),
                )
            }
            return MlsNativeGroupLifecycle(
                kind = MlsNativeGroupLifecycle.Kind.AlreadyPresent,
                epoch = currentEpoch ?: 0L,
                operationId = "",
                commit = ByteArray(0),
                commitHash = ByteArray(0),
                welcomes = emptyList(),
                committedLeafSet = byteArrayOf(1),
            )
        }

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

        override suspend fun commitGroupChecked(
            operationId: String,
            acceptedEpoch: Long,
            acceptedCommitHash: ByteArray,
        ): MlsGroupCommitFlushResult {
            // This fake's first refusal happens before any native/provider work, unlike production's
            // Boolean false. Old pending-receipt tests model only this explicitly proven case.
            val definitelyNotStarted = failFirstGroupCommit && groupCommitAttempts == 0
            return if (commitGroup(operationId, acceptedEpoch, acceptedCommitHash)) {
                MlsGroupCommitFlushResult.Applied
            } else if (definitelyNotStarted) {
                MlsGroupCommitFlushResult.NotStarted
            } else {
                MlsGroupCommitFlushResult.Unknown
            }
        }

        override suspend fun commitGroup(
            operationId: String,
            acceptedEpoch: Long,
            acceptedCommitHash: ByteArray,
        ): Boolean {
            groupCommitAttempts++
            if (failFirstGroupCommit && groupCommitAttempts == 1) return false
            if (commitMode != CommitMode.Normal) {
                currentEpoch = acceptedEpoch // simulate native state changing before an interrupted flush result
                if (commitMode == CommitMode.ApplyThenCancel) throw CancellationException("native flush interrupted")
                if (commitMode == CommitMode.ApplyThenFalse) return false
                error("native flush interrupted")
            }
            val expectedOperation = if (freshMembershipCommit) "pending-membership" else "pending-self-update"
            if (operationId != expectedOperation ||
                !acceptedCommitHash.contentEquals(selfUpdateHash) || acceptedEpoch != (currentEpoch ?: 0L) + 1
            ) return false
            currentEpoch = acceptedEpoch
            acceptedSelfUpdateCount++
            return true
        }

        override suspend fun discardGroup(operationId: String): Boolean {
            discardGroupCalls++
            return true
        }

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

    private class FakeVerdictVault : ProtectedSecretVault {
        private val rows = mutableMapOf<String, ByteArray>()
        override suspend fun read(name: String): ProtectedSecretRead =
            rows[name]?.let { ProtectedSecretRead.Available(SecretMaterial(it)) } ?: ProtectedSecretRead.Absent
        override suspend fun write(name: String, material: SecretMaterial): ProtectedSecretWrite {
            rows[name] = material.bytes()
            return ProtectedSecretWrite.Stored
        }
        override suspend fun delete(name: String) { rows.remove(name)?.fill(0) }
    }

    private class FakeAcknowledgementQueue(initial: List<MlsWelcomeAcknowledgement>) : MlsWelcomeAcknowledgementStore {
        val entries = initial.toMutableList()
        var pendingCalls = 0
            private set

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

        override suspend fun pending(): MlsWelcomeAcknowledgementPending {
            pendingCalls++
            return MlsWelcomeAcknowledgementPending.Available(entries.toList())
        }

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
        suspicions: MlsForkSuspicionStore = InMemoryMlsForkSuspicionStore(),
        schedules: MlsSelfUpdateCadenceStore = UnavailableMlsSelfUpdateCadenceStore,
        echoMode: EchoMode = EchoMode.Off,
        failFirstGroupCommit: Boolean = false,
        freshMembershipCommit: Boolean = false,
        acceptMode: AcceptMode = AcceptMode.Valid,
        commitMode: CommitMode = CommitMode.Normal,
        historyStorage: KeyHistoryStorage = InMemoryKeyHistoryStorage(),
        identity: DeviceIdentity = FakeIdentity(myDeviceId),
        owner: LocalDataOwner = FakeOwner(accountId),
        nowMillis: () -> Long = { 1_700_000_000_000L },
        pageFor: (Long, Long) -> List<MlsGroupCommitEvent>,
    ): Harness {
        val directory = FakeDirectory(groupIdText, pageFor, echoMode, accountId, myDeviceId, senderAccountId, senderDeviceId, freshMembershipCommit, acceptMode)
        val history = KeyHistoryRepository(historyStorage)
        if (echoMode != EchoMode.Off) {
            val peer = DeviceKeyRecord(senderAccountId, senderDeviceId, 1, TEST_ECHO_PIN)
            history.observe(peer)
            history.approve(peer.accountId, peer.deviceId, peer.keyVersion, peer.signingKeyFingerprint)
        }
        val native = FakeNative(
            initialEpoch = (heldEpoch as? MlsNativeGroupEpoch.Present)?.value,
            outcomes = nativeOutcomes,
            echoMode = echoMode,
            failFirstGroupCommit = failFirstGroupCommit,
            freshMembershipCommit = freshMembershipCommit,
            commitMode = commitMode,
        )
        val coordinator = MlsDeviceLifecycleCoordinator(
            source = directory,
            native = native,
            owner = owner,
            identity = identity,
            keyHistory = history,
            acknowledgements = acknowledgements,
            ioDispatcher = dispatcher,
            suspicions = suspicions,
            selfUpdateSchedules = schedules,
            nowMillis = nowMillis,
        )
        return Harness(coordinator, directory, native)
    }

    private class RefusingVerdictStore : MlsForkSuspicionStore {
        var writes = 0
        override suspend fun read(deviceId: String, conversationId: String) = MlsForkSuspicionRead.None
        override suspend fun suspicions(deviceId: String): List<MlsForkSuspicion>? = null
        override suspend fun record(deviceId: String, suspicion: MlsForkSuspicion): Boolean { writes++; return false }
    }

    private class ThrowingIncidentStore : MlsSelfUpdateCadenceStore {
        var writes = 0
        var resolves = 0
        override suspend fun schedules(deviceId: String): List<MlsSelfUpdateSchedule>? = null
        override suspend fun schedule(deviceId: String, conversationId: String): MlsSelfUpdateSchedule? = null
        override suspend fun recordAccepted(deviceId: String, conversationId: String, acceptedAtMillis: Long) = false
        override suspend fun requestImmediate(deviceId: String, conversationId: String) = false
        override suspend fun recordForkIncident(deviceId: String, conversationId: String, epoch: Long, divergentPeerCount: Int, detectedAtMillis: Long): Boolean {
            writes++
            error("incident store failed")
        }
        override suspend fun resolveForkIncidents(deviceId: String, conversationId: String, consistentEpoch: Long): Boolean {
            resolves++
            return false
        }
    }

    private class Harness(
        val coordinator: MlsDeviceLifecycleCoordinator,
        val directory: FakeDirectory,
        val native: FakeNative,
    )
}

private const val TEST_ECHO_PIN = "SHA256:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
private enum class EchoMode { Off, Matching, Divergent, Cancel }
private enum class AcceptMode { Valid, Failure, Mismatch, BlankReceipt, Cancel, Throw }
private enum class CommitMode { Normal, ApplyThenCancel, ApplyThenThrow, ApplyThenFalse }

private fun testEchoFrame(group: ByteArray, account: String, device: String, epoch: Long, sequence: Long, hash: ByteArray, fingerprint: Int): ByteArray {
    fun longBytes(value: Long) = ByteArray(8) { index -> (value ushr (56 - index * 8)).toByte() }
    fun frame(field: ByteArray): ByteArray = byteArrayOf((field.size ushr 24).toByte(), (field.size ushr 16).toByte(), (field.size ushr 8).toByte(), field.size.toByte()) + field
    val fields = listOf(group, account.encodeToByteArray(), device.encodeToByteArray(), longBytes(epoch), longBytes(sequence), hash, ByteArray(32) { fingerprint.toByte() }, ByteArray(32) { 1 }, ByteArray(64) { 2 })
    return byteArrayOf(1) + fields.fold(ByteArray(0)) { bytes, field -> bytes + frame(field) }
}
