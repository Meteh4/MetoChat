package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.network.e2ee.MlsClaimedKeyPackageDto
import com.metoly.metochat.core.network.e2ee.MlsEpochCommitDto
import com.metoly.metochat.core.network.e2ee.MlsEpochCommitRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsEpochEventDto
import com.metoly.metochat.core.network.e2ee.MlsEpochWelcomeDto
import com.metoly.metochat.core.network.e2ee.MlsPendingCommitInboxDto
import com.metoly.metochat.core.network.e2ee.MlsPreparedEpochCommitDto
import com.metoly.metochat.core.network.e2ee.MlsWireRecipientDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

/** Product orchestration only: the signed Welcome and SQLCipher rollback are Rust tests. */
internal class MlsEpochWelcomeReceiverTest {
    private val alice = "11111111-1111-1111-1111-111111111111"
    private val bob = "22222222-2222-2222-2222-222222222222"
    private val conversation = "33333333-3333-3333-3333-333333333333"
    private val commit = "44444444-4444-4444-4444-444444444444"
    private val device = "bob-desktop-03"
    private val owner = FakeLocalDataOwner(bob)
    private val native = FakeEpochWelcomeStore(bob)
    private val remote = FakeEpochWelcomeRemote()

    private fun member(user: String, id: String, revision: Long) = MlsWireRecipientDto(
        userId = user, revision = revision, deviceId = id, signatureKey = "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=",
        credentialIdentity = "metochat:mls:v1:$user:$id",
    )

    private fun row() = MlsEpochWelcomeDto(
        conversationId = conversation, commitId = commit, senderId = alice,
        senderDeviceId = "alice-phone-01", groupId = "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=",
        fromEpoch = 1, toEpoch = 2, fromMembershipRevision = 4, toMembershipRevision = 5,
        fromRoster = listOf(member(alice, "alice-phone-01", 1), member(bob, "bob-phone-01", 1)),
        toRoster = listOf(member(alice, "alice-phone-01", 1), member(bob, "bob-phone-01", 2),
            member(bob, device, 2)),
        welcomeWire = "AgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgI=", wireVersion = 1,
        packageRef = "AwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwM=", deliveryOrder = 13,
        createdAt = Instant.parse("2026-11-02T12:00:00Z"),
    )

    @Test
    fun ackOccursOnlyAfterNativeJoinAndLostServerAckRetriesDurableReceipt() = runTest {
        remote.rows += row()
        val receiver = MlsEpochWelcomeReceiver(remote, native, owner)
        remote.failAck = true
        assertFalse(receiver.synchronize(bob, device))
        assertEquals(listOf(commit), native.stored)
        assertEquals(listOf(MlsRotationReceipt(conversation, commit)), native.pending)
        assertEquals(emptyList(), remote.acked)
        remote.failAck = false
        assertTrue(receiver.synchronize(bob, device))
        assertEquals(listOf(commit), native.stored) // Never creates a second group.
        assertEquals(listOf(commit), remote.acked)
        assertEquals(emptyList(), native.pending)
        assertTrue(receiver.synchronize(bob, device))
        assertEquals(listOf(commit), remote.acked) // Exact native replay does not re-ACK.
    }

    @Test
    fun missingDeviceOrOwnerChangeNeverAcknowledges() = runTest {
        remote.rows += row().copy(toRoster = row().toRoster.dropLast(1))
        val receiver = MlsEpochWelcomeReceiver(remote, native, owner)
        assertFalse(receiver.synchronize(bob, device))
        assertEquals(emptyList(), native.stored)
        assertEquals(emptyList(), remote.acked)
        remote.rows.clear()
        remote.rows += row()
        remote.onFetch = { owner.userId.value = alice }
        assertFalse(receiver.synchronize(bob, device))
        assertEquals(emptyList(), native.stored)
        assertEquals(emptyList(), remote.acked)
    }

    @Test
    fun nativeRejectionNeverSendsServerReceipt() = runTest {
        remote.rows += row()
        native.reject = true
        assertFalse(MlsEpochWelcomeReceiver(remote, native, owner).synchronize(bob, device))
        assertEquals(emptyList(), remote.acked)
    }
}

private class FakeEpochWelcomeStore(private val account: String) : MlsNativeEpochWelcomeStore {
    val stored = mutableListOf<String>()
    val pending = mutableListOf<MlsRotationReceipt>()
    var reject = false
    override suspend fun acceptEpochWelcome(ownerId: String, recipientDeviceId: String,
        welcome: MlsEpochWelcomeDto): Boolean {
        check(ownerId == account && recipientDeviceId == "bob-desktop-03")
        if (reject) return false
        if (welcome.commitId !in stored) {
            stored += welcome.commitId
            pending += MlsRotationReceipt(welcome.conversationId, welcome.commitId)
        }
        return true
    }
    override suspend fun unacknowledgedEpochWelcomes(ownerId: String): List<MlsRotationReceipt> {
        check(ownerId == account)
        return pending.toList()
    }
    override suspend fun markEpochWelcomeAcknowledged(ownerId: String, receipt: MlsRotationReceipt) {
        check(ownerId == account && pending.remove(receipt))
    }
}

private class FakeEpochWelcomeRemote : MlsEpochCommitRemoteDataSource {
    val rows = mutableListOf<MlsEpochWelcomeDto>()
    val acked = mutableListOf<String>()
    var failAck = false
    var onFetch: () -> Unit = {}
    override suspend fun welcomeInbox(recipientDeviceId: String, beforeCreatedAt: Instant?,
        beforeCommitId: String?, limit: Int): List<MlsEpochWelcomeDto> {
        check(recipientDeviceId == "bob-desktop-03")
        onFetch()
        return rows.filter { beforeCreatedAt == null || it.createdAt < beforeCreatedAt ||
            it.createdAt == beforeCreatedAt && it.commitId < beforeCommitId.orEmpty() }.take(limit)
    }
    override suspend fun pendingCommitInbox(recipientDeviceId: String, beforeCreatedAt: Instant?,
        beforeCommitId: String?, limit: Int): List<MlsPendingCommitInboxDto> = error("Unused")
    override suspend fun acknowledgeWelcome(conversationId: String, commitId: String,
        recipientDeviceId: String): Boolean {
        check(recipientDeviceId == "bob-desktop-03")
        if (failAck) return false
        acked += commitId
        return true
    }
    override suspend fun claimPackage(senderDeviceId: String, conversationId: String,
        commitId: String, fromEpoch: Long, recipientUserId: String, recipientDeviceId: String,
        expectedRevision: Long, expectedSignatureKey: String): MlsClaimedKeyPackageDto = error("Unused")
    override suspend fun publish(prepared: MlsPreparedEpochCommitDto): MlsEpochCommitDto = error("Unused")
    override suspend fun confirm(conversationId: String, commitId: String,
        senderDeviceId: String): MlsEpochCommitDto? = error("Unused")
    override suspend fun welcome(conversationId: String, commitId: String,
        recipientDeviceId: String): MlsEpochWelcomeDto? = error("Unused")
    override suspend fun acknowledgeCommit(conversationId: String, commitId: String,
        recipientDeviceId: String): Boolean = error("Unused")
    override suspend fun activate(conversationId: String, commitId: String,
        senderDeviceId: String): Boolean = error("Unused")
    override suspend fun eventsAfter(conversationId: String, recipientDeviceId: String,
        afterDeliveryOrder: Long?, limit: Int): List<MlsEpochEventDto> = error("Unused")
}
