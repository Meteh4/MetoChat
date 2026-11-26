@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.data.device.DeviceDirectoryEntry
import com.metoly.metochat.core.data.device.DeviceKeyHistoryEntry
import com.metoly.metochat.core.data.device.MlsDeviceDirectorySource
import com.metoly.metochat.core.data.device.MlsGroupCommitReceipt
import com.metoly.metochat.core.data.device.MlsKeyPackageEntry
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.model.user.LocalDeviceInfo
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest

/**
 * P04-059's native executor against fakes: readd KeyPackage selection, native staging,
 * exact DS receipt match and provider flush, plus the unavailable reboot guard.
 *
 * A failed or mismatched DS response is an unknown outcome: staging is not discarded or flushed.
 * A plan the mailbox cannot cover is never executed partially, and unavailable reboot never stages,
 * contacts the DS, or spends an attempt.
 */
class MlsForkRecoveryNativeExecutorTest {
    private val groupIdText = Base64.Default.encode(ByteArray(16) { (it + 1).toByte() })
    private val groupIdBytes = ByteArray(16) { (it + 1).toByte() }
    private val ownDevice = "device-a"
    private val peer = "account-b" to "device-b"
    private val conversation = "conversation-1"

    @Test
    fun readdStagesOnlyTheNamedDevicesFlushesTheExactReceiptAndRecovers() = runTest {
        val adapter = FakeForkAdapter(staged = stagedLifecycle(MlsNativeGroupLifecycle.Kind.ForkReadded))
        val directory = FakeForkDirectory(groupIdText, mailbox())
        val executor = NativeMlsForkRecoveryExecutor(adapter, directory)

        val outcome = executor.readd("account-a", ownDevice, conversation, setOf(peer))

        assertEquals(MlsForkRecoveryOutcome.Recovered, outcome)
        assertEquals(1, adapter.readdCalls, "one native staging call")
        assertEquals(0, adapter.rebootCalls)
        assertContentEquals(groupIdBytes, adapter.lastGroupIds.single(), "staged under the conversation's group id")
        // Only the named divergent leaf's package is offered; the sender's own mailbox row is not.
        assertEquals(
            listOf("tls-package-b".encodeToByteArray().toList()),
            adapter.lastPackages.map { it.toList() },
        )
        assertEquals(1, directory.acceptCalls.size, "the DS receipt is requested exactly once")
        assertEquals(groupIdText, directory.acceptCalls.single().groupId)
        assertEquals(1, adapter.commitCalls, "the staged commit is flushed only after the receipt matched")
        assertEquals("op-fork-1", adapter.lastOperationId)
        assertEquals(0, adapter.discardCalls, "a matched receipt is never discarded")
    }

    @Test
    fun readdFailsClosedWhenADivergentDeviceHasNoKeyPackage() = runTest {
        val adapter = FakeForkAdapter(staged = stagedLifecycle(MlsNativeGroupLifecycle.Kind.ForkReadded))
        val directory = FakeForkDirectory(
            groupIdText,
            // The mailbox holds the own row and the other peer only: the named device is missing.
            listOf(ownRow(), packageRow("account-c", "device-c", "tls-package-c")),
        )
        val executor = NativeMlsForkRecoveryExecutor(adapter, directory)

        val outcome = executor.readd("account-a", ownDevice, conversation, setOf(peer))

        assertEquals(MlsForkRecoveryOutcome.Failed, outcome)
        assertEquals(0, adapter.readdCalls, "a plan the mailbox cannot cover is never staged")
        assertTrue(directory.acceptCalls.isEmpty())
        assertEquals(0, adapter.commitCalls)
    }

    @Test
    fun readdKeepsStagingWhenTheDsResponseIsUnknown() = runTest {
        val adapter = FakeForkAdapter(staged = stagedLifecycle(MlsNativeGroupLifecycle.Kind.ForkReadded))
        val directory = FakeForkDirectory(groupIdText, mailbox(), accept = Accept.Refuse)
        val executor = NativeMlsForkRecoveryExecutor(adapter, directory)

        val outcome = executor.readd("account-a", ownDevice, conversation, setOf(peer))

        assertEquals(MlsForkRecoveryOutcome.Uncertain, outcome)
        assertEquals(1, adapter.readdCalls)
        assertEquals(0, adapter.discardCalls, "the DS may have accepted despite the failed response")
        assertEquals(0, adapter.commitCalls, "nothing reaches the provider without an accepted receipt")
    }

    @Test
    fun readdKeepsStagingWhenTheReceiptDoesNotDescribeTheStagedCommit() = runTest {
        val adapter = FakeForkAdapter(staged = stagedLifecycle(MlsNativeGroupLifecycle.Kind.ForkReadded))
        val directory = FakeForkDirectory(groupIdText, mailbox(), accept = Accept.CorruptHash)
        val executor = NativeMlsForkRecoveryExecutor(adapter, directory)

        val outcome = executor.readd("account-a", ownDevice, conversation, setOf(peer))

        assertEquals(MlsForkRecoveryOutcome.Uncertain, outcome)
        assertEquals(0, adapter.discardCalls, "a mismatched response does not prove rejection")
        assertEquals(0, adapter.commitCalls, "a mismatched receipt is never flushed")
    }

    @Test
    fun readdFailsClosedWhenNativeStagingFails() = runTest {
        val adapter = FakeForkAdapter(staged = null)
        val directory = FakeForkDirectory(groupIdText, mailbox())
        val executor = NativeMlsForkRecoveryExecutor(adapter, directory)

        val outcome = executor.readd("account-a", ownDevice, conversation, setOf(peer))

        assertEquals(MlsForkRecoveryOutcome.Failed, outcome)
        assertEquals(1, adapter.readdCalls)
        assertTrue(directory.acceptCalls.isEmpty(), "no DS claim is made without a staged commit")
        assertEquals(0, adapter.commitCalls)
    }

    @Test
    fun aMalformedKeyPackageForACoveredDeviceFailsClosed() = runTest {
        val adapter = FakeForkAdapter(staged = stagedLifecycle(MlsNativeGroupLifecycle.Kind.ForkReadded))
        val directory = FakeForkDirectory(
            groupIdText,
            listOf(
                ownRow(),
                MlsKeyPackageEntry(
                    accountId = peer.first,
                    deviceId = peer.second,
                    keyVersion = 1,
                    ciphersuite = "0x0001",
                    keyPackage = "!!!not-base64!!!",
                ),
            ),
        )
        val executor = NativeMlsForkRecoveryExecutor(adapter, directory)

        val outcome = executor.readd("account-a", ownDevice, conversation, setOf(peer))

        assertEquals(MlsForkRecoveryOutcome.Failed, outcome)
        assertEquals(0, adapter.readdCalls, "an undecodable package is never staged as a partial plan")
        assertTrue(directory.acceptCalls.isEmpty())
    }

    @Test
    fun directRebootRefusesBeforeReadingTheDirectoryOrStaging() = runTest {
        val adapter = FakeForkAdapter(staged = stagedLifecycle(MlsNativeGroupLifecycle.Kind.ForkRebooted))
        val directory = FakeForkDirectory(groupIdText, mailbox())
        val executor = NativeMlsForkRecoveryExecutor(adapter, directory)

        assertFalse(executor.supports(MlsForkRecoveryPlan.Reboot))
        assertEquals(MlsForkRecoveryOutcome.Failed, executor.reboot("account-a", ownDevice, conversation))
        assertEquals(0, directory.groupReads)
        assertEquals(0, directory.packageReads)
        assertTrue(directory.acceptCalls.isEmpty())
        assertEquals(0, adapter.rebootCalls)
        assertEquals(0, adapter.commitCalls)
        assertEquals(0, adapter.discardCalls)
    }

    @Test
    fun unavailableRebootDoesNotConsumeAttemptsOrClearTheSuspicion() = runTest {
        val adapter = FakeForkAdapter(staged = stagedLifecycle(MlsNativeGroupLifecycle.Kind.ForkRebooted))
        val directory = FakeForkDirectory(groupIdText, mailbox())
        val executor = NativeMlsForkRecoveryExecutor(adapter, directory)
        val owner = object : LocalDataOwner { override val userId = MutableStateFlow<String?>("account-a") }
        val identity = object : DeviceIdentity {
            override fun deviceInfo() = LocalDeviceInfo(ownDevice, "recovery-test", DevicePlatform.ANDROID)
        }
        // A broad, known peer set is accepted by the protected store and selects reboot.
        val broad = (0..MlsForkReaddMaxDevices).map { "account" to "device-$it" }.toSet()
        for (attempts in 0..1) {
            val vault = RecoveryFakeVault()
            val original = MlsForkSuspicion(conversation, epoch = 6, divergentPeerDevices = broad, recoveryAttemptsStarted = attempts)
            assertTrue(
                ProtectedMlsForkSuspicionStore(vault, ownerId = { "account-a" }).record(ownDevice, original),
                "broad suspicion must be persisted before testing the reboot guard",
            )
            repeat(3) {
                val store = ProtectedMlsForkSuspicionStore(vault, ownerId = { "account-a" })
                val coordinator = MlsForkRecoveryCoordinator(store, executor, owner, identity)
                assertEquals(MlsForkRecoveryResult.Unavailable, coordinator.recoverAfterUserConfirmation(conversation))
                assertEquals(original, (store.read(ownDevice, conversation) as MlsForkSuspicionRead.Suspected).suspicion)
            }
        }
        // An unknown set also selects reboot, but the protected store currently rejects it.
        // Test the coordinator with its in-memory implementation; this is not durable coverage.
        val unknown = MlsForkSuspicion(conversation, epoch = 6, divergentPeerDevices = emptySet(), recoveryAttemptsStarted = 1)
        val protectedStore = ProtectedMlsForkSuspicionStore(RecoveryFakeVault(), ownerId = { "account-a" })
        assertFalse(protectedStore.record(ownDevice, unknown), "protected unknown-set support is still missing")
        val unknownStore = InMemoryMlsForkSuspicionStore()
        assertTrue(unknownStore.record(ownDevice, unknown))
        repeat(3) {
            assertEquals(
                MlsForkRecoveryResult.Unavailable,
                MlsForkRecoveryCoordinator(unknownStore, executor, owner, identity).recoverAfterUserConfirmation(conversation),
            )
            assertEquals(unknown, (unknownStore.read(ownDevice, conversation) as MlsForkSuspicionRead.Suspected).suspicion)
        }
        val spentStore = InMemoryMlsForkSuspicionStore()
        val spent = MlsForkSuspicion(conversation, epoch = 6, divergentPeerDevices = emptySet(), recoveryAttemptsStarted = 2)
        assertTrue(spentStore.record(ownDevice, spent))
        assertEquals(
            MlsForkRecoveryResult.Stopped,
            MlsForkRecoveryCoordinator(spentStore, executor, owner, identity).recoverAfterUserConfirmation(conversation),
        )
        assertEquals(spent, (spentStore.read(ownDevice, conversation) as MlsForkSuspicionRead.Suspected).suspicion)
        assertEquals(0, directory.groupReads)
        assertEquals(0, directory.packageReads)
        assertTrue(directory.acceptCalls.isEmpty())
        assertEquals(0, adapter.rebootCalls)
        assertEquals(0, adapter.commitCalls)
    }

    @Test
    fun anAcceptedReceiptWithARefusedFlushFailsClosedWithoutDiscardingTheClaim() = runTest {
        val adapter = FakeForkAdapter(
            staged = stagedLifecycle(MlsNativeGroupLifecycle.Kind.ForkReadded),
            commitResult = false,
        )
        val directory = FakeForkDirectory(groupIdText, mailbox())
        val executor = NativeMlsForkRecoveryExecutor(adapter, directory)

        val outcome = executor.readd("account-a", ownDevice, conversation, setOf(peer))

        assertEquals(MlsForkRecoveryOutcome.Uncertain, outcome)
        assertEquals(1, directory.acceptCalls.size, "the DS claim was made")
        assertEquals(1, adapter.commitCalls, "the flush was attempted")
        assertEquals(
            0,
            adapter.discardCalls,
            "an accepted claim stays available for a later flush, exactly as on the membership path",
        )
    }

    @Test
    fun unknownReceiptAndFlushFailureBlockASecondNativeAttemptAfterRestart() = runTest {
        val owner = object : LocalDataOwner { override val userId = MutableStateFlow<String?>("account-a") }
        val identity = object : DeviceIdentity {
            override fun deviceInfo() = LocalDeviceInfo(ownDevice, "recovery-test", DevicePlatform.ANDROID)
        }
        for ((accept, flushSucceeds) in listOf(Accept.Refuse to true, Accept.CorruptHash to true, Accept.Echo to false)) {
            val vault = RecoveryFakeVault()
            val adapter = FakeForkAdapter(staged = stagedLifecycle(MlsNativeGroupLifecycle.Kind.ForkReadded), commitResult = flushSucceeds)
            val directory = FakeForkDirectory(groupIdText, mailbox(), accept = accept)
            val executor = NativeMlsForkRecoveryExecutor(adapter, directory)
            val store = ProtectedMlsForkSuspicionStore(vault, ownerId = { "account-a" })
            val suspicion = MlsForkSuspicion(conversation, epoch = 6, divergentPeerDevices = setOf(peer))
            assertTrue(store.record(ownDevice, suspicion))

            assertEquals(
                MlsForkRecoveryResult.Unavailable,
                MlsForkRecoveryCoordinator(store, executor, owner, identity).recoverAfterUserConfirmation(conversation),
            )
            val reopened = ProtectedMlsForkSuspicionStore(vault, ownerId = { "account-a" })
            val saved = (reopened.read(ownDevice, conversation) as MlsForkSuspicionRead.Suspected).suspicion
            assertTrue(saved.recoveryInFlight)
            assertEquals(1, saved.recoveryAttemptsStarted)
            assertEquals(
                MlsForkRecoveryResult.Unavailable,
                MlsForkRecoveryCoordinator(reopened, executor, owner, identity).recoverAfterUserConfirmation(conversation),
            )
            assertEquals(1, directory.acceptCalls.size)
            assertEquals(1, adapter.readdCalls)
            assertEquals(0, adapter.discardCalls)
        }
    }

    @Test
    fun availabilityMirrorsTheBoundNativeAdapter() {
        val enabled = NativeMlsForkRecoveryExecutor(FakeForkAdapter(isEnabled = true), FakeForkDirectory(groupIdText, emptyList()))
        val disabled = NativeMlsForkRecoveryExecutor(FakeForkAdapter(isEnabled = false), FakeForkDirectory(groupIdText, emptyList()))

        assertTrue(enabled.available)
        assertFalse(disabled.available)
        val readd = MlsForkRecoveryPlan.Readd(setOf(peer))
        assertTrue(enabled.supports(readd))
        assertFalse(disabled.supports(readd))
        assertFalse(enabled.supports(MlsForkRecoveryPlan.Reboot))
        assertFalse(disabled.supports(MlsForkRecoveryPlan.Reboot))
        assertFalse(enabled.supports(MlsForkRecoveryPlan.Stop))
    }

    // -----------------------------------------------------------------------------------------
    // Fakes
    // -----------------------------------------------------------------------------------------

    private fun stagedLifecycle(kind: MlsNativeGroupLifecycle.Kind) = MlsNativeGroupLifecycle(
        kind = kind,
        epoch = 7,
        operationId = "op-fork-1",
        commit = "staged-fork-commit".encodeToByteArray(),
        commitHash = ByteArray(32) { 0x42 },
        welcomes = listOf("welcome-bytes".encodeToByteArray()),
        selectedKeyPackages = listOf("selected-package".encodeToByteArray()),
    )

    private fun ownRow() = packageRow("account-a", ownDevice, "tls-package-own")

    private fun packageRow(accountId: String, deviceId: String, payload: String) = MlsKeyPackageEntry(
        accountId = accountId,
        deviceId = deviceId,
        keyVersion = 1,
        ciphersuite = "0x0001",
        keyPackage = Base64.Default.encode(payload.encodeToByteArray()),
    )

    private fun mailbox() = listOf(ownRow(), packageRow(peer.first, peer.second, "tls-package-b"))

    private class FakeForkAdapter(
        private val isEnabled: Boolean = true,
        private val staged: MlsNativeGroupLifecycle? = null,
        private val commitResult: Boolean = true,
    ) : MlsNativeOutgoingAdapter {
        var readdCalls = 0
            private set
        var rebootCalls = 0
            private set
        var lastGroupIds: List<ByteArray> = emptyList()
            private set
        var lastPackages: List<ByteArray> = emptyList()
            private set
        var commitCalls = 0
            private set
        var discardCalls = 0
            private set
        var lastOperationId: String? = null
            private set

        override val enabled: Boolean get() = isEnabled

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

        override suspend fun readdForkGroup(
            accountId: String,
            deviceId: String,
            groupId: ByteArray,
            memberKeyPackages: List<ByteArray>,
        ): MlsNativeGroupLifecycle? {
            readdCalls++
            lastGroupIds = listOf(groupId.copyOf())
            lastPackages = memberKeyPackages.map { it.copyOf() }
            return staged
        }

        override suspend fun rebootForkGroup(
            accountId: String,
            deviceId: String,
            oldGroupId: ByteArray,
            newGroupId: ByteArray,
            memberKeyPackages: List<ByteArray>,
        ): MlsNativeGroupLifecycle? {
            rebootCalls++
            lastGroupIds = listOf(oldGroupId.copyOf(), newGroupId.copyOf())
            lastPackages = memberKeyPackages.map { it.copyOf() }
            return staged
        }

        override suspend fun commitGroup(
            operationId: String,
            acceptedEpoch: Long,
            acceptedCommitHash: ByteArray,
        ): Boolean {
            commitCalls++
            lastOperationId = operationId
            return commitResult
        }

        override suspend fun discardGroup(operationId: String): Boolean {
            discardCalls++
            return true
        }
    }

    private class RecoveryFakeVault : ProtectedSecretVault {
        private val rows = linkedMapOf<String, ByteArray>()

        override suspend fun read(name: String): ProtectedSecretRead =
            rows[name]?.let { ProtectedSecretRead.Available(SecretMaterial(it)) } ?: ProtectedSecretRead.Absent

        override suspend fun write(name: String, material: SecretMaterial): ProtectedSecretWrite {
            rows[name] = material.bytes()
            return ProtectedSecretWrite.Stored
        }

        override suspend fun delete(name: String) {
            rows.remove(name)?.fill(0)
        }
    }

    private enum class Accept { Echo, Refuse, CorruptHash }

    private class FakeForkDirectory(
        private val groupIdText: String,
        private val packages: List<MlsKeyPackageEntry>,
        private val accept: Accept = Accept.Echo,
    ) : MlsDeviceDirectorySource {
        data class AcceptCall(
            val conversationId: String,
            val groupId: String,
            val epoch: Long,
            val claimedPriorEpoch: Long,
            val commitHash: String,
            val keyPackages: List<String>,
        )

        val acceptCalls = mutableListOf<AcceptCall>()
        var groupReads = 0
            private set
        var packageReads = 0
            private set

        override suspend fun loadDirectory(accountId: String): AppResult<List<DeviceDirectoryEntry>, String> =
            AppResult.Failure("not read by fork recovery")

        override suspend fun loadHistory(deviceId: String): AppResult<List<DeviceKeyHistoryEntry>, String> =
            AppResult.Failure("not read by fork recovery")

        override suspend fun loadOrCreateGroupId(conversationId: String): AppResult<String, String> {
            groupReads++
            return AppResult.Success(groupIdText)
        }

        override suspend fun loadKeyPackages(conversationId: String): AppResult<List<MlsKeyPackageEntry>, String> {
            packageReads++
            return AppResult.Success(packages)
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
            acceptCalls += AcceptCall(conversationId, groupId, epoch, claimedPriorEpoch, commitHash, keyPackages)
            val receipt = MlsGroupCommitReceipt(
                receiptId = "receipt-fork",
                groupId = groupId,
                epoch = epoch,
                commitSeq = 9,
                claimedPriorEpoch = claimedPriorEpoch,
                supersedesSeq = null,
                commitHash = if (accept == Accept.CorruptHash) "00".repeat(32) else commitHash,
                acceptedAt = "2026-11-25T00:00:00Z",
            )
            return when (accept) {
                Accept.Refuse -> AppResult.Failure("EM017 wrong_mls_group")
                Accept.Echo, Accept.CorruptHash -> AppResult.Success(receipt)
            }
        }
    }
}
