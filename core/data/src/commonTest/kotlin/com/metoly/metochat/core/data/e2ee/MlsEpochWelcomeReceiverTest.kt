package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.network.e2ee.MlsAckedTargetActivationHintDto
import com.metoly.metochat.core.network.e2ee.MlsClaimedKeyPackageDto
import com.metoly.metochat.core.network.e2ee.MlsEpochCommitDto
import com.metoly.metochat.core.network.e2ee.MlsEpochCommitRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsEpochEventDto
import com.metoly.metochat.core.network.e2ee.MlsEpochWelcomeDto
import com.metoly.metochat.core.network.e2ee.MlsGroupExitBoundaryDto
import com.metoly.metochat.core.network.e2ee.MlsPendingCommitInboxDto
import com.metoly.metochat.core.network.e2ee.MlsPreparedEpochCommitDto
import com.metoly.metochat.core.network.e2ee.MlsWireRecipientDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** Product orchestration only: the signed Welcome and SQLCipher rollback are Rust tests. */
@OptIn(ExperimentalCoroutinesApi::class)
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
        val joins = mutableListOf<Pair<String, String>>()
        val receiver = MlsEpochWelcomeReceiver(remote, native, owner,
            onNativeGroupJoined = { user, chat -> joins += user to chat })
        remote.failAck = true
        assertFalse(receiver.synchronize(bob, device))
        assertEquals(listOf(commit), native.stored)
        assertEquals(listOf(MlsRotationReceipt(conversation, commit)), native.pending)
        assertEquals(emptyList(), remote.acked)
        assertEquals(listOf(bob to conversation), joins)
        remote.failAck = false
        assertTrue(receiver.synchronize(bob, device))
        assertEquals(listOf(commit), native.stored) // Never creates a second group.
        assertEquals(listOf(commit), remote.acked)
        assertEquals(emptyList(), native.pending)
        assertTrue(receiver.synchronize(bob, device))
        assertEquals(listOf(commit), remote.acked) // Exact native replay does not re-ACK.
        assertEquals(listOf(bob to conversation), joins) // No duplicate join hint on ACK retry.
    }

    @Test
    fun openChatAndForegroundShareOneJoinAndNeverRaceTheKeyPackage() = runTest {
        remote.rows += row()
        val blocked = CompletableDeferred<Unit>()
        remote.fetchBarrier = blocked
        val receiver = MlsEpochWelcomeReceiver(remote, native, owner)
        val foreground = async { receiver.synchronize(bob, device) }
        runCurrent()
        val openedChat = async { receiver.synchronize(bob, device) }
        runCurrent()
        assertEquals(1, remote.fetchCalls, "the second scan waits before reading the same Welcome")
        assertEquals(emptyList(), native.stored)
        blocked.complete(Unit)
        assertTrue(foreground.await())
        assertTrue(openedChat.await())
        assertEquals(2, remote.fetchCalls)
        assertEquals(listOf(commit), native.stored)
        assertEquals(listOf(commit), remote.acked)
        assertEquals(listOf(commit), remote.activated)
    }

    @Test
    fun targetAcknowledgedWhileAuthorOrAnotherTargetIsOfflineRetriesExactNativeReceipt() = runTest {
        remote.rows += row()
        remote.activationNotReady = true
        val receiver = MlsEpochWelcomeReceiver(remote, native, owner)
        assertFalse(receiver.synchronize(bob, device))
        assertEquals(listOf(commit), native.stored)
        assertEquals(listOf(MlsRotationReceipt(conversation, commit)), native.pending)
        assertEquals(listOf(commit), remote.acked)
        assertEquals(emptyList(), remote.activated)
        // The server inbox already excluded this ACKed Welcome. Only the durable native
        // receipt can now retry activation when the author/last target eventually ACKs.
        remote.activationNotReady = false
        assertTrue(receiver.synchronize(bob, device))
        assertEquals(listOf(commit), native.stored)
        assertEquals(listOf(commit, commit), remote.acked) // Idempotent exact server receipt.
        assertEquals(listOf(commit), remote.activated)
        assertEquals(emptyList(), native.pending)
    }

    @Test
    fun activationCommittedButResponseLostRetriesWithoutNewGroupOrWelcome() = runTest {
        remote.rows += row()
        remote.activationResponseLost = true
        val receiver = MlsEpochWelcomeReceiver(remote, native, owner)
        assertFalse(receiver.synchronize(bob, device))
        assertEquals(listOf(commit), native.stored)
        assertEquals(listOf(commit), remote.activated)
        assertEquals(listOf(MlsRotationReceipt(conversation, commit)), native.pending)
        assertTrue(receiver.synchronize(bob, device))
        assertEquals(listOf(commit), native.stored)
        assertEquals(listOf(commit), remote.activated)
        assertEquals(emptyList(), native.pending)
    }

    @Test
    fun olderBuildAlreadyAcknowledgedWelcomeFinishesFromExactPersistedNativeJoin() = runTest {
        remote.rows += row()
        remote.acked += commit // Older client already sent server ACK and cleared its marker.
        native.stored += commit
        assertTrue(MlsEpochWelcomeReceiver(remote, native, owner).synchronize(bob, device))
        assertEquals(listOf(commit), native.stored) // No fresh KeyPackage/group.
        assertEquals(emptyList(), native.pending)
        assertEquals(listOf(commit), remote.activated)
        assertEquals(listOf(commit, commit), remote.acked) // Exact idempotent re-ACK.
    }

    @Test
    fun malformedAcknowledgedTargetPageStopsBeforeAnyNativeReplayOrActivation() = runTest {
        remote.rows += row()
        remote.acked += commit
        native.stored += commit
        var nativeCalls = 0
        native.onAccept = { nativeCalls++ }
        val hint = MlsAckedTargetActivationHintDto(conversation, commit, row().createdAt)
        remote.hintOverride = listOf(hint, hint)
        assertFalse(MlsEpochWelcomeReceiver(remote, native, owner).synchronize(bob, device))
        assertEquals(0, nativeCalls)
        assertEquals(emptyList(), remote.activated)
    }

    @Test
    fun acknowledgedServerHintWithoutTheStoredNativeGroupCannotActivate() = runTest {
        remote.rows += row()
        remote.acked += commit // SQL receipt is never native MLS proof.
        native.reject = true
        assertFalse(MlsEpochWelcomeReceiver(remote, native, owner).synchronize(bob, device))
        assertEquals(emptyList(), remote.activated)
        assertEquals(listOf(commit), remote.acked)
        native.reject = false
        remote.substitutedWelcome = row().copy(commitId =
            "55555555-5555-5555-5555-555555555555",
            acknowledgedAt = Instant.parse("2026-11-02T12:00:01Z"))
        assertFalse(MlsEpochWelcomeReceiver(remote, native, owner).synchronize(bob, device))
        assertEquals(emptyList(), native.stored)
        assertEquals(emptyList(), remote.activated)
    }

    @Test
    fun accountSwitchAfterTargetActivationCannotClearPreviousOwnersNativeReceipt() = runTest {
        remote.rows += row()
        remote.onActivate = { owner.userId.value = alice }
        assertFalse(MlsEpochWelcomeReceiver(remote, native, owner).synchronize(bob, device))
        assertEquals(listOf(commit), remote.activated)
        assertEquals(listOf(MlsRotationReceipt(conversation, commit)), native.pending)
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

    @Test
    fun formerInstallationRejoinsOnlyWithItsExactServerExitBoundary() = runTest {
        val previous = row()
        remote.rows += previous.copy(
            fromEpoch = 2, toEpoch = 3, fromMembershipRevision = 5,
            toMembershipRevision = 6, fromRoster = listOf(previous.fromRoster.first()),
            toRoster = listOf(previous.fromRoster.first(), previous.toRoster.last()),
        )
        native.requiresBoundary = true
        val receiver = MlsEpochWelcomeReceiver(remote, native, owner)
        assertFalse(receiver.synchronize(bob, device))
        assertEquals(emptyList(), remote.acked)
        assertEquals(emptyList(), native.stored)
        val boundary = MlsGroupExitBoundaryDto(fromEpoch = 1, fromMembershipRevision = 4)
        remote.boundary = boundary
        assertTrue(receiver.synchronize(bob, device))
        assertEquals(boundary, native.receivedBoundary)
        assertEquals(listOf(commit), native.stored)
        assertEquals(listOf(commit), remote.acked)
        assertEquals(List(2) { Triple(device, conversation, commit) }, remote.boundaryRequests)
    }

    @Test
    fun invalidExitBoundaryOrAccountSwitchNeverAcknowledgesTheWelcome() = runTest {
        remote.rows += row()
        remote.boundary = MlsGroupExitBoundaryDto(fromEpoch = 0, fromMembershipRevision = 4)
        assertFalse(MlsEpochWelcomeReceiver(remote, native, owner).synchronize(bob, device))
        assertEquals(emptyList(), native.stored)
        assertEquals(emptyList(), remote.acked)
        remote.boundary = MlsGroupExitBoundaryDto(fromEpoch = 1, fromMembershipRevision = 4)
        remote.onBoundary = { owner.userId.value = alice }
        assertFalse(MlsEpochWelcomeReceiver(remote, native, owner).synchronize(bob, device))
        assertEquals(emptyList(), native.stored)
        assertEquals(emptyList(), remote.acked)
    }

    @Test
    fun replacementInstallationCanJoinEvenWhenTotalRosterSizeDoesNotGrow() = runTest {
        val original = row()
        remote.rows += original.copy(toRoster = listOf(original.fromRoster.first(),
            original.toRoster.last())) // Bob's old phone leaves when the new desktop joins.
        assertTrue(MlsEpochWelcomeReceiver(remote, native, owner).synchronize(bob, device))
        assertEquals(listOf(commit), native.stored)
        assertEquals(listOf(commit), remote.acked)
    }

    @Test
    fun successorSenderKeySubstitutionNeverReachesNativeOrGetsAnAck() = runTest {
        val original = row()
        remote.rows += original.copy(toRoster = original.toRoster.map { member ->
            if (member.userId == alice) member.copy(signatureKey = "changed-sender-key") else member
        })
        assertFalse(MlsEpochWelcomeReceiver(remote, native, owner).synchronize(bob, device))
        assertEquals(emptyList(), native.stored)
        assertEquals(emptyList(), remote.acked)
    }

    @Test
    fun failedChatDoesNotStarveOtherChatsOrTheNextInboxPage() = runTest {
        // First page: one malformed target and 49 independent chats. Second page: one more.
        remote.rows += (51 downTo 1).map { index ->
            row().copy(
                conversationId = "${index.toString().padStart(8, '0')}-3333-3333-3333-333333333333",
                commitId = "${index.toString().padStart(8, '0')}-4444-4444-4444-444444444444",
                toRoster = if (index == 51) row().toRoster.dropLast(1) else row().toRoster,
            )
        }
        val receiver = MlsEpochWelcomeReceiver(remote, native, owner)
        assertFalse(receiver.synchronize(bob, device))
        assertEquals(50, native.stored.size)
        assertEquals(50, remote.acked.size)
        assertEquals(emptyList(), native.pending)
        assertFalse(receiver.synchronize(bob, device)) // Cursor did not permanently skip the bad chat.
        assertEquals(50, native.stored.size)
        assertEquals(50, remote.acked.size)
    }

    @Test
    fun oneLostNativeReceiptAckStillAllowsOtherReceiptsAndRetainsExactRetry() = runTest {
        val missing = MlsRotationReceipt(conversation, commit)
        val independent = MlsRotationReceipt(
            "55555555-5555-5555-5555-555555555555",
            "66666666-6666-6666-6666-666666666666",
        )
        native.pending += listOf(missing, independent)
        remote.failAckIds += missing.commitId
        val receiver = MlsEpochWelcomeReceiver(remote, native, owner)
        assertFalse(receiver.synchronize(bob, device))
        assertEquals(listOf(independent.commitId), remote.acked)
        assertEquals(listOf(missing), native.pending)
        remote.failAckIds.clear()
        assertTrue(receiver.synchronize(bob, device))
        assertEquals(listOf(independent.commitId, missing.commitId), remote.acked)
        assertEquals(emptyList(), native.pending)
    }

    @Test
    fun nativeJoinWithoutDurableRetryReceiptCannotAuthorizeServerAck() = runTest {
        remote.rows += row()
        native.omitReceipt = true
        assertFalse(MlsEpochWelcomeReceiver(remote, native, owner).synchronize(bob, device))
        assertEquals(listOf(commit), native.stored)
        assertEquals(emptyList(), native.pending)
        assertEquals(emptyList(), remote.acked)
    }

    @Test
    fun unorderedSuccessorPageCannotConsumeNativeKeyPackages() = runTest {
        remote.rows += listOf(
            row().copy(commitId = "33333333-3333-3333-3333-333333333333"),
            row().copy(commitId = "55555555-5555-5555-5555-555555555555"),
        )
        assertFalse(MlsEpochWelcomeReceiver(remote, native, owner).synchronize(bob, device))
        assertEquals(emptyList(), native.stored)
        assertEquals(emptyList(), remote.acked)
    }

    @Test
    fun ownerSwitchAfterSuccessorJoinStopsBeforeAnyServerAckOrSecondChat() = runTest {
        remote.rows += listOf(
            row().copy(commitId = "55555555-5555-5555-5555-555555555555"), row(),
        )
        native.onAccept = { owner.userId.value = alice }
        assertFalse(MlsEpochWelcomeReceiver(remote, native, owner).synchronize(bob, device))
        assertEquals(1, native.stored.size)
        assertEquals(emptyList(), remote.acked)
    }
}

private class FakeEpochWelcomeStore(private val account: String) : MlsNativeEpochWelcomeStore {
    val stored = mutableListOf<String>()
    val pending = mutableListOf<MlsRotationReceipt>()
    var reject = false
    var omitReceipt = false
    var requiresBoundary = false
    var receivedBoundary: MlsGroupExitBoundaryDto? = null
    var onAccept: () -> Unit = {}
    override suspend fun acceptEpochWelcome(ownerId: String, recipientDeviceId: String,
        welcome: MlsEpochWelcomeDto): Boolean {
        check(ownerId == account && recipientDeviceId == "bob-desktop-03")
        if (reject || requiresBoundary) return false
        if (welcome.commitId !in stored) {
            stored += welcome.commitId
            if (!omitReceipt) pending += MlsRotationReceipt(welcome.conversationId, welcome.commitId)
        }
        onAccept()
        return true
    }
    override suspend fun acceptRejoinEpochWelcome(ownerId: String, recipientDeviceId: String,
        welcome: MlsEpochWelcomeDto, exit: MlsGroupExitBoundaryDto): Boolean {
        if (!requiresBoundary) return false
        receivedBoundary = exit
        requiresBoundary = false
        return acceptEpochWelcome(ownerId, recipientDeviceId, welcome)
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
    val activated = mutableListOf<String>()
    var failAck = false
    var activationNotReady = false
    var activationResponseLost = false
    var onActivate: () -> Unit = {}
    val failAckIds = mutableSetOf<String>()
    var onFetch: () -> Unit = {}
    var onBoundary: () -> Unit = {}
    var boundary: MlsGroupExitBoundaryDto? = null
    val boundaryRequests = mutableListOf<Triple<String, String, String>>()
    var hintOverride: List<MlsAckedTargetActivationHintDto>? = null
    var fetchBarrier: CompletableDeferred<Unit>? = null
    var fetchCalls = 0
    override suspend fun rejoinExitBoundary(recipientDeviceId: String, conversationId: String,
        commitId: String, packageRef: String): MlsGroupExitBoundaryDto? {
        check(packageRef.isNotBlank())
        boundaryRequests += Triple(recipientDeviceId, conversationId, commitId)
        onBoundary()
        return boundary
    }
    override suspend fun welcomeInbox(recipientDeviceId: String, beforeCreatedAt: Instant?,
        beforeCommitId: String?, limit: Int): List<MlsEpochWelcomeDto> {
        check(recipientDeviceId == "bob-desktop-03")
        fetchCalls++
        fetchBarrier?.await()
        onFetch()
        return rows.filter { row -> row.commitId !in acked &&
            (beforeCreatedAt == null || row.createdAt < beforeCreatedAt ||
                row.createdAt == beforeCreatedAt && row.commitId < beforeCommitId.orEmpty())
        }.take(limit)
    }
    override suspend fun acknowledgedTargetActivationInbox(recipientDeviceId: String,
        beforeCreatedAt: Instant?, beforeCommitId: String?, limit: Int):
        List<MlsAckedTargetActivationHintDto> {
        check(recipientDeviceId == "bob-desktop-03")
        return (hintOverride ?: rows.filter { it.commitId in acked && it.commitId !in activated }
            .map { MlsAckedTargetActivationHintDto(it.conversationId, it.commitId, it.createdAt) })
            .filter { beforeCreatedAt == null || it.createdAt < beforeCreatedAt ||
                it.createdAt == beforeCreatedAt && it.commitId < beforeCommitId.orEmpty() }
            .take(limit)
    }
    override suspend fun pendingCommitInbox(recipientDeviceId: String, beforeCreatedAt: Instant?,
        beforeCommitId: String?, limit: Int): List<MlsPendingCommitInboxDto> = error("Unused")
    override suspend fun acknowledgeWelcome(conversationId: String, commitId: String,
        recipientDeviceId: String): Boolean {
        check(recipientDeviceId == "bob-desktop-03")
        if (failAck || commitId in failAckIds) return false
        acked += commitId
        return true
    }
    override suspend fun claimPackage(senderDeviceId: String, conversationId: String,
        commitId: String, fromEpoch: Long, recipientUserId: String, recipientDeviceId: String,
        expectedRevision: Long, expectedSignatureKey: String): MlsClaimedKeyPackageDto = error("Unused")
    override suspend fun claimPackages(senderDeviceId: String, conversationId: String,
        commitId: String, fromEpoch: Long, targets: List<MlsWireRecipientDto>):
        List<MlsClaimedKeyPackageDto> = error("Unused")
    override suspend fun publish(prepared: MlsPreparedEpochCommitDto): MlsEpochCommitDto = error("Unused")
    override suspend fun confirm(conversationId: String, commitId: String,
        senderDeviceId: String): MlsEpochCommitDto? = error("Unused")
    var substitutedWelcome: MlsEpochWelcomeDto? = null
    override suspend fun welcome(conversationId: String, commitId: String,
        recipientDeviceId: String): MlsEpochWelcomeDto? {
        check(recipientDeviceId == "bob-desktop-03")
        return substitutedWelcome ?: rows.singleOrNull { it.conversationId == conversationId &&
            it.commitId == commitId }?.copy(acknowledgedAt =
            if (commitId in acked) Instant.parse("2026-11-02T12:00:01Z") else null)
    }
    override suspend fun acknowledgeCommit(conversationId: String, commitId: String,
        recipientDeviceId: String): Boolean = error("Unused")
    override suspend fun activate(conversationId: String, commitId: String,
        senderDeviceId: String): Boolean {
        check(senderDeviceId == "bob-desktop-03" && commitId in acked)
        onActivate()
        if (activationNotReady) return false
        if (activationResponseLost) {
            activationResponseLost = false
            activated += commitId // Server committed, but the response never reached the client.
            error("Lost activation response")
        }
        if (commitId !in activated) activated += commitId
        return true
    }
    override suspend fun eventsAfter(conversationId: String, recipientDeviceId: String,
        afterDeliveryOrder: Long?, limit: Int): List<MlsEpochEventDto> = error("Unused")
}
