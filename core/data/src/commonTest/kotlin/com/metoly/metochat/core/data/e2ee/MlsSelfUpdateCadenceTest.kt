@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.MlsProposalIntent
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.domain.device.MlsForkIncident
import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.model.user.LocalDeviceInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest

class MlsSelfUpdateCadenceTest {
    @Test
    fun acceptedTimestampPersistsAcrossStoreInstancesAndImmediateFlagClears() = runTest {
        val vault = CadenceFakeVault()
        val first = ProtectedMlsSelfUpdateCadenceStore(vault, ownerId = { "owner-a" })
        assertTrue(first.requestImmediate("device-a", "conversation-a"))
        assertEquals(true, first.schedule("device-a", "conversation-a")?.immediate)
        assertTrue(first.recordAccepted("device-a", "conversation-a", 100L))

        val reopened = ProtectedMlsSelfUpdateCadenceStore(vault, ownerId = { "owner-a" })
        assertEquals(
            MlsSelfUpdateSchedule("conversation-a", lastAcceptedAtMillis = 100L, immediate = false),
            reopened.schedule("device-a", "conversation-a"),
        )
    }

    @Test
    fun pendingAcceptedUpdateDoesNotEraseImmediateSecurityMarker() = runTest {
        val vault = CadenceFakeVault()
        val store = ProtectedMlsSelfUpdateCadenceStore(vault, ownerId = { "owner-a" })
        assertTrue(store.requestImmediate("device-a", "conversation-a"))
        assertTrue(store.recordPendingAccepted("device-a", "conversation-a", 100L))
        val reopened = ProtectedMlsSelfUpdateCadenceStore(vault, ownerId = { "owner-a" })
        assertEquals(MlsSelfUpdateSchedule("conversation-a", 100L, immediate = true), reopened.schedule("device-a", "conversation-a"))
        assertFalse(reopened.recordPendingAccepted("device-a", "conversation-a", -1L))
        assertTrue(reopened.recordAccepted("device-a", "conversation-a", 101L))
        assertEquals(MlsSelfUpdateSchedule("conversation-a", 101L, immediate = false), reopened.schedule("device-a", "conversation-a"))
    }

    @Test
    fun forkIncidentIsDurableAndClearsOnlyAfterConsistentEpoch() = runTest {
        val vault = CadenceFakeVault()
        val first = ProtectedMlsSelfUpdateCadenceStore(vault, ownerId = { "owner-a" })
        assertTrue(first.recordForkIncident("device-a", "conversation-a", 9L, 2, 123L))

        val reopened = ProtectedMlsSelfUpdateCadenceStore(vault, ownerId = { "owner-a" })
        assertEquals(
            listOf(MlsForkIncident("conversation-a", 9L, 2, 123L)),
            reopened.forkIncidents("device-a"),
        )
        assertTrue(reopened.resolveForkIncidents("device-a", "conversation-a", consistentEpoch = 8L))
        assertEquals(1, reopened.forkIncidents("device-a")?.size)
        assertTrue(reopened.resolveForkIncidents("device-a", "conversation-a", consistentEpoch = 9L))
        assertEquals(emptyList(), reopened.forkIncidents("device-a"))
    }

    @Test
    fun boundedIncidentStoreRefusesNewRowsInsteadOfEvictingUnresolvedWarnings() = runTest {
        val vault = CadenceFakeVault()
        val store = ProtectedMlsSelfUpdateCadenceStore(vault, ownerId = { "owner-a" })
        repeat(256) { index ->
            assertTrue(
                store.recordForkIncident(
                    deviceId = "device-a",
                    conversationId = "conversation-$index",
                    epoch = 1L,
                    divergentPeerCount = 1,
                    detectedAtMillis = index.toLong(),
                ),
            )
        }

        assertFalse(
            store.recordForkIncident(
                deviceId = "device-a",
                conversationId = "conversation-overflow",
                epoch = 1L,
                divergentPeerCount = 1,
                detectedAtMillis = 300L,
            ),
        )
        // A repeated observation for an already retained incident updates it even at capacity.
        assertTrue(store.recordForkIncident("device-a", "conversation-0", 1L, 2, 1L))

        val reopened = ProtectedMlsSelfUpdateCadenceStore(vault, ownerId = { "owner-a" })
        val incidents = reopened.forkIncidents("device-a").orEmpty()
        assertEquals(256, incidents.size)
        assertEquals(2, incidents.first { it.conversationId == "conversation-0" }.divergentPeerCount)
        assertTrue(incidents.none { it.conversationId == "conversation-overflow" })
    }

    @Test
    fun malformedForkIncidentMetadataIsRefused() = runTest {
        val store = ProtectedMlsSelfUpdateCadenceStore(CadenceFakeVault(), ownerId = { "owner-a" })
        assertFalse(store.recordForkIncident("device-a", "conversation-a", 0L, 1, 1L))
        assertFalse(store.recordForkIncident("device-a", "conversation-a", 4L, 0, 1L))
        assertFalse(store.recordForkIncident("device-a", "conversation-a", 4L, 1, -1L))
    }

    @Test
    fun metadataFromAnotherOwnerIsNeverOverwritten() = runTest {
        val vault = CadenceFakeVault()
        val ownerA = ProtectedMlsSelfUpdateCadenceStore(vault, ownerId = { "owner-a" })
        assertTrue(ownerA.recordAccepted("device-a", "conversation-a", 50L))
        val before = vault.snapshot()
        val ownerAKey = before.keys.single()
        val ownerAValue = before.getValue(ownerAKey)
        val ownerB = ProtectedMlsSelfUpdateCadenceStore(vault, ownerId = { "owner-b" })
        assertTrue(ownerB.requestImmediate("device-a", "conversation-a"))
        assertEquals(true, ownerB.schedule("device-a", "conversation-a")?.immediate)
        assertEquals(ownerAValue, vault.snapshot()[ownerAKey])
        assertEquals(50L, ownerA.schedule("device-a", "conversation-a")?.lastAcceptedAtMillis)
    }

    @Test
    fun invalidIdentifiersAndNegativeTimestampsAreRefused() = runTest {
        val store = ProtectedMlsSelfUpdateCadenceStore(CadenceFakeVault(), ownerId = { "owner-a" })
        assertFalse(store.requestImmediate("device/a", "conversation-a"))
        assertFalse(store.recordAccepted("device-a", "", 1L))
        assertFalse(store.recordAccepted("device-a", "conversation-a", -1L))
    }

    @Test
    fun immediateScheduleSurvivesBoundedRetentionAheadOfScheduledEntries() = runTest {
        val store = ProtectedMlsSelfUpdateCadenceStore(CadenceFakeVault(), ownerId = { "owner-a" })
        repeat(256) { index ->
            assertTrue(store.recordAccepted("device-a", "scheduled-$index", index.toLong()))
        }

        assertTrue(store.requestImmediate("device-a", "security-event"))

        val schedules = store.schedules("device-a").orEmpty()
        assertEquals(256, schedules.size)
        assertTrue(schedules.first().immediate)
        assertEquals("security-event", schedules.first().conversationId)
    }

    @Test
    fun immediateRequestIsRefusedIfTheBoundedStoreCannotRetainItsRetryMarker() = runTest {
        val store = ProtectedMlsSelfUpdateCadenceStore(CadenceFakeVault(), ownerId = { "owner-a" })
        repeat(256) { index ->
            assertTrue(store.requestImmediate("device-a", "incident-${index.toString().padStart(3, '0')}"))
        }

        assertFalse(store.requestImmediate("device-a", "incident-999"))
        assertEquals(256, store.schedules("device-a")?.size)
        assertNull(store.schedule("device-a", "incident-999"))
    }

    @Test
    fun fullImmediateStoreNeverEvictsExistingMarkerForAnEarlierSortedRequest() = runTest {
        val vault = CadenceFakeVault()
        val store = ProtectedMlsSelfUpdateCadenceStore(vault, ownerId = { "owner-a" })
        repeat(256) { index ->
            assertTrue(store.requestImmediate("device-a", "incident-${index.toString().padStart(3, '0')}"))
        }
        val before = vault.snapshot()
        assertFalse(store.requestImmediate("device-a", "aaa-new"))
        assertEquals(before, vault.snapshot())
        assertEquals(true, store.schedule("device-a", "incident-255")?.immediate)
        assertNull(store.schedule("device-a", "aaa-new"))
        assertTrue(store.recordAccepted("device-a", "incident-255", 100L))
    }

    @Test
    fun duplicateAuthenticatedCadenceEntriesAreUnavailableAndNotRewritten() = runTest {
        val vault = CadenceFakeVault()
        val store = ProtectedMlsSelfUpdateCadenceStore(vault, ownerId = { "owner-a" })
        vault.seed("""{"ownerId":"owner-a","deviceId":"device-a","conversations":[{"conversationId":"a","immediate":false},{"conversationId":"a","immediate":true}]}""")
        val duplicateSchedules = vault.snapshot()
        assertNull(store.schedules("device-a"))
        assertFalse(store.recordAccepted("device-a", "a", 10L))
        assertEquals(duplicateSchedules, vault.snapshot())
        vault.seed("""{"ownerId":"owner-a","deviceId":"device-a","forkIncidents":[{"conversationId":"a","epoch":1,"divergentPeerCount":1,"detectedAtMillis":1},{"conversationId":"a","epoch":1,"divergentPeerCount":1,"detectedAtMillis":2}]}""")
        val duplicateIncidents = vault.snapshot()
        assertNull(store.forkIncidents("device-a"))
        assertFalse(store.recordForkIncident("device-a", "a", 1L, 1, 3L))
        assertEquals(duplicateIncidents, vault.snapshot())
    }

    @Test
    fun protectedCadenceReadAndWritePropagateCancellationAndWipeWriteMaterial() = runTest {
        val vault = CadenceFakeVault()
        val store = ProtectedMlsSelfUpdateCadenceStore(vault, ownerId = { "owner-a" })
        vault.cancelRead = true
        assertFailsWith<CancellationException> { store.schedules("device-a") }
        vault.cancelRead = false
        vault.cancelWrite = true
        assertFailsWith<CancellationException> { store.requestImmediate("device-a", "a") }
        assertTrue(vault.lastWriteMaterial!!.bytes().all { it == 0.toByte() })
    }

    @Test
    fun unreadableCadenceSnapshotDoesNotStartAnyForegroundUpdate() = runTest {
        val store = FakeCadenceStore().apply { unreadable = true }
        val lifecycle = FakeCadenceLifecycle()
        scheduler(store, lifecycle, now = NOW).runDue()
        assertTrue(lifecycle.intents.isEmpty())
        store.unreadable = false
        scheduler(store, lifecycle, now = NOW).runDue()
        assertEquals(3, lifecycle.intents.size)
    }

    @Test
    fun potentiallyTruncatedLedgerQueuesKnownGroupsButNeverClaimsAllOrStartsAllGroupRecovery() = runTest {
        val store = FakeCadenceStore()
        val lifecycle = FakeCadenceLifecycle()
        val coordinator = scheduler(store, lifecycle, now = NOW, leaf = FakeCadenceLeafStore(mayBeTruncated = true))
        assertFalse(coordinator.requestImmediateForJoinedGroups())
        assertEquals(3, lifecycle.intents.size)
        val result = coordinator.recoverRejectedForJoinedGroups()
        assertFalse(result.available)
        assertTrue(lifecycle.recoveryAttempts.isEmpty())
    }

    @Test
    fun unknownJoinInLedgerCannotBeReportedAsAnAllGroupScan() = runTest {
        val store = FakeCadenceStore()
        val lifecycle = FakeCadenceLifecycle()
        val coordinator = scheduler(store, lifecycle, now = NOW, leaf = FakeCadenceLeafStore(unknownJoin = true))
        assertFalse(coordinator.requestImmediateForJoinedGroups())
        assertEquals(3, lifecycle.intents.size)
        assertFalse(coordinator.recoverRejectedForJoinedGroups().available)
        assertTrue(lifecycle.recoveryAttempts.isEmpty())
    }

    @Test
    fun missingLedgerIsNotReportedAsAnEmptySuccessfulRecovery() = runTest {
        val lifecycle = FakeCadenceLifecycle()
        val coordinator = scheduler(FakeCadenceStore(), lifecycle, now = NOW, leaf = FakeCadenceLeafStore(missingRecord = true))
        assertFalse(coordinator.requestImmediateForJoinedGroups())
        assertFalse(coordinator.recoverRejectedForJoinedGroups().available)
        assertTrue(lifecycle.intents.isEmpty())
        assertTrue(lifecycle.recoveryAttempts.isEmpty())
    }

    @Test
    fun foregroundPassSelfUpdatesNeverUpdatedAndSevenDayDueConversationsOnly() = runTest {
        val store = FakeCadenceStore().apply {
            accepted("conversation-fresh", NOW - SEVEN_DAYS + 1L)
            accepted("conversation-due", NOW - SEVEN_DAYS)
        }
        val lifecycle = FakeCadenceLifecycle()
        val coordinator = scheduler(store, lifecycle, now = NOW)

        coordinator.runDue()

        assertEquals(listOf("conversation-new", "conversation-due"), lifecycle.intents.map { it.first })
        assertTrue(lifecycle.intents.all { it.second == MlsProposalIntent.SelfUpdate })
        assertTrue(lifecycle.recoveryAttempts.isEmpty(), "scheduled cadence must not trigger rejected-commit recovery")
        assertEquals(NOW, store.schedule("device-a", "conversation-new")?.lastAcceptedAtMillis)
        assertEquals(NOW, store.schedule("device-a", "conversation-due")?.lastAcceptedAtMillis)
        assertEquals(NOW - SEVEN_DAYS + 1L, store.schedule("device-a", "conversation-fresh")?.lastAcceptedAtMillis)
    }

    @Test
    fun scheduledCadenceRecordsOnlyAppliedSelfUpdatesWhenEchoDiverges() = runTest {
        val store = FakeCadenceStore()
        val lifecycle = FakeCadenceLifecycle().apply {
            proposalResults["conversation-new"] = MlsSelfUpdateProposalResult.DivergentAfterApply(true)
            proposalResults["conversation-fresh"] = MlsSelfUpdateProposalResult.DivergentAfterApply(false)
            proposalResults["conversation-due"] = MlsSelfUpdateProposalResult.Refused
        }
        scheduler(store, lifecycle, now = NOW).runDue()
        assertEquals(NOW, store.schedule("device-a", "conversation-new")?.lastAcceptedAtMillis)
        assertNull(store.schedule("device-a", "conversation-fresh")?.lastAcceptedAtMillis)
        assertNull(store.schedule("device-a", "conversation-due")?.lastAcceptedAtMillis)
        assertEquals(3, lifecycle.intents.size)
    }

    @Test
    fun immediateCadenceRecordsDivergentAppliedUpdateButKeepsUnappliedMarker() = runTest {
        val store = FakeCadenceStore()
        val lifecycle = FakeCadenceLifecycle().apply {
            proposalResults["conversation-new"] = MlsSelfUpdateProposalResult.DivergentAfterApply(true)
            proposalResults["conversation-fresh"] = MlsSelfUpdateProposalResult.DivergentAfterApply(false)
            proposalResults["conversation-due"] = MlsSelfUpdateProposalResult.Refused
        }
        assertTrue(scheduler(store, lifecycle, now = NOW).requestImmediateForJoinedGroups())
        assertEquals(NOW, store.schedule("device-a", "conversation-new")?.lastAcceptedAtMillis)
        assertEquals(false, store.schedule("device-a", "conversation-new")?.immediate)
        assertEquals(true, store.schedule("device-a", "conversation-fresh")?.immediate)
        assertEquals(true, store.schedule("device-a", "conversation-due")?.immediate)
    }

    @Test
    fun pendingDivergentUpdateKeepsImmediateMarkerDespiteRecordingItsAcceptance() = runTest {
        val store = FakeCadenceStore()
        val lifecycle = FakeCadenceLifecycle().apply {
            proposalResults["conversation-new"] = MlsSelfUpdateProposalResult.DivergentAfterApply(true, pending = true)
        }
        assertTrue(scheduler(store, lifecycle, now = NOW).requestImmediate("conversation-new"))
        assertEquals(NOW, store.schedule("device-a", "conversation-new")?.lastAcceptedAtMillis)
        assertEquals(true, store.schedule("device-a", "conversation-new")?.immediate)
    }

    @Test
    fun suspectedCompromiseQueuesAndAttemptsEveryLocallyJoinedGroup() = runTest {
        val store = FakeCadenceStore()
        val lifecycle = FakeCadenceLifecycle()
        val coordinator = scheduler(store, lifecycle, now = NOW)

        assertTrue(coordinator.requestImmediateForJoinedGroups())

        assertEquals(
            listOf("conversation-new", "conversation-fresh", "conversation-due"),
            lifecycle.intents.map { it.first },
        )
        assertTrue(lifecycle.intents.all { it.second == MlsProposalIntent.SelfUpdate })
        assertTrue(lifecycle.intents.all { store.schedule("device-a", it.first)?.immediate == false })
        assertTrue(lifecycle.intents.all { store.schedule("device-a", it.first)?.lastAcceptedAtMillis == NOW })
    }

    @Test
    fun explicitRecoveryScansJoinedGroupsAndRecordsOnlyLocallyAcceptedReplacement() = runTest {
        val store = FakeCadenceStore()
        val lifecycle = FakeCadenceLifecycle().apply {
            recoveryResults["conversation-new"] = MlsRejectedCommitRecoveryResult.Recovered
            recoveryResults["conversation-fresh"] = MlsRejectedCommitRecoveryResult.NoRejectedCommit
            recoveryResults["conversation-due"] = MlsRejectedCommitRecoveryResult.Refused
        }
        val coordinator = scheduler(store, lifecycle, now = NOW)

        val summary = coordinator.recoverRejectedForJoinedGroups()

        assertEquals(3, summary.eligibleGroups)
        assertEquals(1, summary.recovered)
        assertEquals(1, summary.noRejectedCommit)
        assertEquals(1, summary.refused)
        assertEquals(
            listOf("conversation-new", "conversation-fresh", "conversation-due"),
            lifecycle.recoveryAttempts,
        )
        assertEquals(NOW, store.schedule("device-a", "conversation-new")?.lastAcceptedAtMillis)
        assertNull(store.schedule("device-a", "conversation-fresh")?.lastAcceptedAtMillis)
        assertNull(store.schedule("device-a", "conversation-due")?.lastAcceptedAtMillis)
        assertTrue(lifecycle.intents.isEmpty(), "manual recovery is not a generic self-update")
    }

    @Test
    fun pendingRecoveryAccountingPreservesImmediateRequestsForResolvedAndUnresolvedCases() = runTest {
        val store = FakeCadenceStore()
        for (conversation in listOf("conversation-new", "conversation-fresh", "conversation-due")) {
            assertTrue(store.requestImmediate("device-a", conversation))
        }
        val lifecycle = FakeCadenceLifecycle().apply {
            recoveryResults["conversation-new"] = MlsRejectedCommitRecoveryResult.RecoveredPending
            recoveryResults["conversation-fresh"] = MlsRejectedCommitRecoveryResult.PendingRecoveryUnresolved
            recoveryResults["conversation-due"] = MlsRejectedCommitRecoveryResult.DivergentAfterApply(true, pending = true)
        }
        val summary = scheduler(store, lifecycle, now = NOW).recoverRejectedForJoinedGroups()
        assertEquals(1, summary.recovered)
        assertEquals(2, summary.refused)
        for (conversation in listOf("conversation-new", "conversation-fresh", "conversation-due")) {
            assertEquals(NOW, store.schedule("device-a", conversation)?.lastAcceptedAtMillis)
            assertEquals(true, store.schedule("device-a", conversation)?.immediate)
        }
    }

    @Test
    fun forkSuspectedRecoveryIsUnresolvedButAppliedReplacementStillAdvancesCadence() = runTest {
        val store = FakeCadenceStore()
        val lifecycle = FakeCadenceLifecycle().apply {
            recoveryResults["conversation-new"] = MlsRejectedCommitRecoveryResult.DivergentAfterApply(true)
            recoveryResults["conversation-fresh"] = MlsRejectedCommitRecoveryResult.DivergentAfterApply(false)
            recoveryResults["conversation-due"] = MlsRejectedCommitRecoveryResult.NoRejectedCommit
        }
        val summary = scheduler(store, lifecycle, now = NOW).recoverRejectedForJoinedGroups()
        assertEquals(3, summary.eligibleGroups)
        assertEquals(0, summary.recovered)
        assertEquals(2, summary.refused)
        assertEquals(1, summary.noRejectedCommit)
        assertEquals(NOW, store.schedule("device-a", "conversation-new")?.lastAcceptedAtMillis)
        assertNull(store.schedule("device-a", "conversation-fresh")?.lastAcceptedAtMillis)
        assertTrue(lifecycle.intents.isEmpty())
    }

    @Test
    fun refusedUpdateDoesNotAdvanceCadenceAndRetriesAtNextPass() = runTest {
        val store = FakeCadenceStore()
        val lifecycle = FakeCadenceLifecycle(success = false)
        val coordinator = scheduler(store, lifecycle, now = NOW)

        coordinator.runDue()
        assertNull(store.schedule("device-a", "conversation-new")?.lastAcceptedAtMillis)
        lifecycle.success = true
        coordinator.runDue()
        assertEquals(NOW, store.schedule("device-a", "conversation-new")?.lastAcceptedAtMillis)
    }

    @Test
    fun immediateSecurityTriggerBypassesSevenDayWindowAndKeepsUnlistedGroupsRetryable() = runTest {
        val store = FakeCadenceStore()
        store.accepted("conversation-incident", NOW - 1L)
        store.requestImmediate("device-a", "conversation-incident")
        val lifecycle = FakeCadenceLifecycle()

        scheduler(store, lifecycle, now = NOW).runDue()

        assertTrue(lifecycle.intents.map { it.first }.contains("conversation-incident"))
        assertEquals(NOW, store.schedule("device-a", "conversation-incident")?.lastAcceptedAtMillis)
        assertEquals(false, store.schedule("device-a", "conversation-incident")?.immediate)
    }

    @Test
    fun clockRollbackFailsTowardImmediateRotation() = runTest {
        val store = FakeCadenceStore().apply { accepted("conversation-new", NOW + 1L) }
        val lifecycle = FakeCadenceLifecycle()
        scheduler(store, lifecycle, now = NOW).runDue()
        assertEquals(
            listOf("conversation-new", "conversation-fresh", "conversation-due"),
            lifecycle.intents.map { it.first },
        )
    }

    private suspend fun scheduler(
        store: MlsSelfUpdateCadenceStore,
        lifecycle: FakeCadenceLifecycle,
        now: Long,
        leaf: MlsLeafProcessingStore = FakeCadenceLeafStore(),
    ): MlsSelfUpdateCadenceCoordinator {
        val startup = MlsReceiveRecoveryStartup(
            MlsReceiveRecoveryPort { MlsRecoveryRun.Completed(emptyList()) },
        )
        startup.runAtStartup(object : MlsProviderStateReader {
            override suspend fun read(localDeviceId: String, groupId: ByteArray): MlsProviderStateRead =
                MlsProviderStateRead.Missing

            override suspend fun checkAvailability(): MlsProviderStateAvailability =
                MlsProviderStateAvailability.Available
        })
        return MlsSelfUpdateCadenceCoordinator(
            owner = CadenceFakeOwner("owner-a"),
            identity = CadenceFakeIdentity,
            leafProcessing = leaf,
            schedules = store,
            startup = startup,
            lifecycle = lifecycle,
            ioDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
            nowMillis = { now },
        )
    }

    private companion object {
        const val NOW = 20L * 24L * 60L * 60L * 1000L
        const val SEVEN_DAYS = 7L * 24L * 60L * 60L * 1000L
    }
}

private class CadenceFakeVault : ProtectedSecretVault {
    private val rows = linkedMapOf<String, ByteArray>()
    var cancelRead = false
    var cancelWrite = false
    var lastWriteMaterial: SecretMaterial? = null
    override suspend fun read(name: String): ProtectedSecretRead {
        if (cancelRead) throw CancellationException("test read cancellation")
        return rows[name]?.let { ProtectedSecretRead.Available(SecretMaterial(it)) } ?: ProtectedSecretRead.Absent
    }
    override suspend fun write(name: String, material: SecretMaterial): ProtectedSecretWrite {
        lastWriteMaterial = material
        if (cancelWrite) throw CancellationException("test write cancellation")
        rows[name] = material.bytes()
        return ProtectedSecretWrite.Stored
    }
    override suspend fun delete(name: String) { rows.remove(name)?.fill(0) }
    fun snapshot(): Map<String, List<Byte>> = rows.mapValues { it.value.toList() }
    fun seed(json: String) { rows["mls-self-update-cadence-v1owner-a:device-a"] = json.encodeToByteArray() }
}

private class CadenceFakeOwner(initial: String?) : LocalDataOwner {
    override val userId = MutableStateFlow(initial)
}

private object CadenceFakeIdentity : DeviceIdentity {
    override fun deviceInfo(): LocalDeviceInfo = LocalDeviceInfo(
        deviceId = "device-a",
        deviceName = "test-device",
        platform = DevicePlatform.ANDROID,
    )
}

private class FakeCadenceLeafStore(
    private val mayBeTruncated: Boolean = false,
    private val unknownJoin: Boolean = false,
    private val missingRecord: Boolean = false,
) : MlsLeafProcessingStore {
    override suspend fun record(event: MlsLeafProcessingEvent): MlsLeafProcessingMutation = MlsLeafProcessingMutation.Applied
    override suspend fun status(deviceId: String): MlsLeafProcessingStatus = MlsLeafProcessingStatus.Available(
        if (missingRecord) null else MlsLeafProcessingRecord(
            deviceId = deviceId,
            conversations = listOf(
                MlsLeafConversationProcessing("conversation-new", 1L, null, 0, 0),
                MlsLeafConversationProcessing("conversation-fresh", 1L, 2L, 0, 0),
                MlsLeafConversationProcessing("conversation-due", 1L, 2L, 0, 0),
            ) + if (unknownJoin) listOf(MlsLeafConversationProcessing("unknown-join", 0L, null, 0, 0)) else emptyList(),
            mayBeTruncated = mayBeTruncated,
        ),
    )
    override suspend fun reachFor(conversationId: String, epoch: Long): MlsLeafEpochReach = MlsLeafEpochReach.Unknown
}

private class FakeCadenceLifecycle(var success: Boolean = true) : MlsOutgoingLifecycle {
    val intents = mutableListOf<Pair<String, MlsProposalIntent>>()
    val proposalResults = mutableMapOf<String, MlsSelfUpdateProposalResult>()
    val recoveryAttempts = mutableListOf<String>()
    val recoveryResults = mutableMapOf<String, MlsRejectedCommitRecoveryResult>()
    override suspend fun ensureConversation(conversationId: String): MlsOutgoingConversation? = null
    override suspend fun propose(conversationId: String, intent: MlsProposalIntent): Boolean {
        intents += conversationId to intent
        return success
    }
    override suspend fun proposeSelfUpdate(conversationId: String): MlsSelfUpdateProposalResult {
        val result = proposalResults[conversationId]
        if (result != null) {
            intents += conversationId to MlsProposalIntent.SelfUpdate
            return result
        }
        return if (propose(conversationId, MlsProposalIntent.SelfUpdate)) MlsSelfUpdateProposalResult.Applied
        else MlsSelfUpdateProposalResult.Refused
    }
    override suspend fun recoverRejectedCommitAfterUserConfirmation(
        conversationId: String,
    ): MlsRejectedCommitRecoveryResult {
        recoveryAttempts += conversationId
        return recoveryResults[conversationId] ?: MlsRejectedCommitRecoveryResult.Refused
    }
}

private class FakeCadenceStoreEntry(
    val lastAcceptedAtMillis: Long?,
    val immediate: Boolean,
)

private class FakeCadenceStore : MlsSelfUpdateCadenceStore {
    private val entries = mutableMapOf<String, FakeCadenceStoreEntry>()
    var unreadable = false
    override suspend fun schedules(deviceId: String): List<MlsSelfUpdateSchedule>? =
        if (unreadable) null else entries.map { (conversationId, entry) ->
            MlsSelfUpdateSchedule(conversationId, entry.lastAcceptedAtMillis, entry.immediate)
        }
    override suspend fun schedule(deviceId: String, conversationId: String): MlsSelfUpdateSchedule? =
        entries[conversationId]?.let { MlsSelfUpdateSchedule(conversationId, it.lastAcceptedAtMillis, it.immediate) }
    override suspend fun recordAccepted(deviceId: String, conversationId: String, acceptedAtMillis: Long): Boolean {
        entries[conversationId] = FakeCadenceStoreEntry(acceptedAtMillis, immediate = false)
        return true
    }
    override suspend fun recordPendingAccepted(deviceId: String, conversationId: String, acceptedAtMillis: Long): Boolean {
        val old = entries[conversationId]
        entries[conversationId] = FakeCadenceStoreEntry(acceptedAtMillis, immediate = old?.immediate ?: false)
        return true
    }
    override suspend fun requestImmediate(deviceId: String, conversationId: String): Boolean {
        val old = entries[conversationId]
        entries[conversationId] = FakeCadenceStoreEntry(old?.lastAcceptedAtMillis, immediate = true)
        return true
    }
    fun accepted(conversationId: String, at: Long) { entries[conversationId] = FakeCadenceStoreEntry(at, immediate = false) }
}
