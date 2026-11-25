@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.data.device.DeviceDirectoryEntry
import com.metoly.metochat.core.data.device.DeviceKeyHistoryEntry
import com.metoly.metochat.core.data.device.MlsDeviceDirectorySource
import com.metoly.metochat.core.data.device.MlsGroupCommitReceipt
import com.metoly.metochat.core.data.device.MlsKeyPackageEntry
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * P04-059's native executor: the ADR 0078 §2 procedure end to end against fakes — KeyPackage
 * selection, native staging, the exact DS receipt match, and only then the provider flush.
 *
 * The guarantee under test is fail-closed staging: a refused or mismatched receipt discards the
 * staged commit instead of flushing it, a plan the mailbox cannot cover is never executed
 * partially, and the reboot half surfaces today's missing DS group-id rotation as a failed
 * attempt rather than a half-applied new group.
 */
class MlsForkRecoveryNativeExecutorTest {
    private val groupIdText = Base64.Default.encode(ByteArray(16) { (it + 1).toByte() })
    private val groupIdBytes = ByteArray(16) { (it + 1).toByte() }
    private val ownDevice = "device-a"
    private val peer = "account-b" to "device-b"
    private val secondPeer = "account-c" to "device-c"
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
    fun readdFailsClosedWhenTheDsReceiptRefusesTheClaim() = runTest {
        val adapter = FakeForkAdapter(staged = stagedLifecycle(MlsNativeGroupLifecycle.Kind.ForkReadded))
        val directory = FakeForkDirectory(groupIdText, mailbox(), accept = Accept.Refuse)
        val executor = NativeMlsForkRecoveryExecutor(adapter, directory)

        val outcome = executor.readd("account-a", ownDevice, conversation, setOf(peer))

        assertEquals(MlsForkRecoveryOutcome.Failed, outcome)
        assertEquals(1, adapter.readdCalls)
        assertEquals(1, adapter.discardCalls, "a refused receipt discards the staged commit")
        assertEquals(0, adapter.commitCalls, "nothing reaches the provider without an accepted receipt")
    }

    @Test
    fun readdFailsClosedWhenTheReceiptDoesNotDescribeTheStagedCommit() = runTest {
        val adapter = FakeForkAdapter(staged = stagedLifecycle(MlsNativeGroupLifecycle.Kind.ForkReadded))
        val directory = FakeForkDirectory(groupIdText, mailbox(), accept = Accept.CorruptHash)
        val executor = NativeMlsForkRecoveryExecutor(adapter, directory)

        val outcome = executor.readd("account-a", ownDevice, conversation, setOf(peer))

        assertEquals(MlsForkRecoveryOutcome.Failed, outcome)
        assertEquals(1, adapter.discardCalls, "a mismatched receipt discards the staged commit")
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
    fun rebootStagesANewGroupIdAndCompletesWhenTheDsAcceptsTheRotation() = runTest {
        val adapter = FakeForkAdapter(staged = stagedLifecycle(MlsNativeGroupLifecycle.Kind.ForkRebooted))
        val directory = FakeForkDirectory(
            groupIdText,
            listOf(
                ownRow(),
                packageRow(peer.first, peer.second, "tls-package-b"),
                packageRow(secondPeer.first, secondPeer.second, "tls-package-c"),
            ),
        )
        val executor = NativeMlsForkRecoveryExecutor(adapter, directory)

        val outcome = executor.reboot("account-a", ownDevice, conversation)

        assertEquals(MlsForkRecoveryOutcome.Recovered, outcome)
        assertEquals(1, adapter.rebootCalls)
        assertEquals(0, adapter.readdCalls)
        val stagedIds = adapter.lastGroupIds
        assertEquals(2, stagedIds.size, "reboot stages old id plus clean-slate id")
        assertContentEquals(groupIdBytes, stagedIds[0], "the old group id is preserved for the staging")
        assertEquals(16, stagedIds[1].size, "the clean-slate id matches the DS's 128-bit id shape")
        assertFalse(stagedIds[1].contentEquals(stagedIds[0]), "the clean-slate id is not a reuse of the old one")
        // Both other devices are re-invited; the sender's own mailbox row is not offered.
        assertEquals(
            listOf("tls-package-b".encodeToByteArray().toList(), "tls-package-c".encodeToByteArray().toList()),
            adapter.lastPackages.map { it.toList() },
        )
        assertEquals(
            Base64.Default.encode(stagedIds[1]),
            directory.acceptCalls.single().groupId,
            "the receipt is claimed under the NEW group id, not the old one",
        )
        assertEquals(1, adapter.commitCalls)
        assertEquals(0, adapter.discardCalls)
    }

    @Test
    fun rebootFailsClosedWhileTheDsStillRefusesTheNewGroupId() = runTest {
        // Today's DS raises EM017 (wrong_mls_group) until a group-id rotation RPC exists; the
        // attempt must burn closed rather than half-apply a group the directory never accepted.
        val adapter = FakeForkAdapter(staged = stagedLifecycle(MlsNativeGroupLifecycle.Kind.ForkRebooted))
        val directory = FakeForkDirectory(groupIdText, mailbox(), accept = Accept.Refuse)
        val executor = NativeMlsForkRecoveryExecutor(adapter, directory)

        val outcome = executor.reboot("account-a", ownDevice, conversation)

        assertEquals(MlsForkRecoveryOutcome.Failed, outcome)
        assertEquals(1, adapter.rebootCalls)
        assertEquals(1, adapter.discardCalls, "the refused staging is discarded")
        assertEquals(0, adapter.commitCalls, "an unaccepted clean-slate group is never flushed")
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

        assertEquals(MlsForkRecoveryOutcome.Failed, outcome)
        assertEquals(1, directory.acceptCalls.size, "the DS claim was made")
        assertEquals(1, adapter.commitCalls, "the flush was attempted")
        assertEquals(
            0,
            adapter.discardCalls,
            "an accepted claim stays available for a later flush, exactly as on the membership path",
        )
    }

    @Test
    fun availabilityMirrorsTheBoundNativeAdapter() {
        val enabled = NativeMlsForkRecoveryExecutor(FakeForkAdapter(isEnabled = true), FakeForkDirectory(groupIdText, emptyList()))
        val disabled = NativeMlsForkRecoveryExecutor(FakeForkAdapter(isEnabled = false), FakeForkDirectory(groupIdText, emptyList()))

        assertTrue(enabled.available)
        assertFalse(disabled.available)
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

        override suspend fun loadDirectory(accountId: String): AppResult<List<DeviceDirectoryEntry>, String> =
            AppResult.Failure("not read by fork recovery")

        override suspend fun loadHistory(deviceId: String): AppResult<List<DeviceKeyHistoryEntry>, String> =
            AppResult.Failure("not read by fork recovery")

        override suspend fun loadOrCreateGroupId(conversationId: String): AppResult<String, String> =
            AppResult.Success(groupIdText)

        override suspend fun loadKeyPackages(conversationId: String): AppResult<List<MlsKeyPackageEntry>, String> =
            AppResult.Success(packages)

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
