@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

internal class MlsInitialWelcomeReceiverTest {
    private val fixture = MlsWelcomeTestFixture
    private val remote = FakeMlsWelcomeRemote()
    private val native = FakeMlsNativeStore()
    private val owner = FakeLocalDataOwner(fixture.bob)
    private val receiver = MlsInitialWelcomeReceiver(remote, native, owner)
    private val prepared = fixture.prepared()
    private val bobWelcome = fixture.received(prepared, prepared.recipients.last())

    @Test
    fun exactDeviceInvitationAcknowledgesOnlyAfterNativeAcceptsAndReopensGroup() = runTest {
        remote.fetched = bobWelcome
        native.joined = false
        assertEquals(MlsInitialJoinOutcome.NativeRejected,
            receiver.receive(fixture.conversation, fixture.bobDevice))
        assertEquals(emptyList(), remote.acknowledgements)
        native.joined = true
        assertEquals(MlsInitialJoinOutcome.Acknowledged(fixture.conversation),
            receiver.receive(fixture.conversation, fixture.bobDevice))
        assertEquals(listOf(fixture.bobDevice), remote.acknowledgements)
        assertEquals(2, native.acceptCalls)
    }

    @Test
    fun localJoinHintRequiresNativeSuccessEvenIfItsServerReceiptIsPending() = runTest {
        remote.fetched = bobWelcome
        val joins = mutableListOf<Pair<String, String>>()
        val receiverWithHint = MlsInitialWelcomeReceiver(remote, native, owner,
            onNativeGroupJoined = { user, conversation -> joins += user to conversation })
        native.joined = false
        assertEquals(MlsInitialJoinOutcome.NativeRejected,
            receiverWithHint.receive(fixture.conversation, fixture.bobDevice))
        assertEquals(emptyList(), joins)

        native.joined = true
        remote.rejectAck = true
        assertEquals(MlsInitialJoinOutcome.ReceiptPending(fixture.conversation),
            receiverWithHint.receive(fixture.conversation, fixture.bobDevice))
        assertEquals(listOf(fixture.bob to fixture.conversation), joins)
    }

    @Test
    fun lostReceiptNeverErasesNativeGroupAndIsRetriedExactly() = runTest {
        remote.fetched = bobWelcome
        remote.rejectAck = true
        assertEquals(MlsInitialJoinOutcome.ReceiptPending(fixture.conversation),
            receiver.receive(fixture.conversation, fixture.bobDevice))
        remote.rejectAck = false
        assertEquals(MlsInitialJoinOutcome.Acknowledged(fixture.conversation),
            receiver.receive(fixture.conversation, fixture.bobDevice))
        assertEquals(listOf(fixture.bobDevice, fixture.bobDevice), remote.acknowledgements)
        assertEquals(2, native.acceptCalls)
    }

    @Test
    fun invalidEnvelopeOrWrongTargetCannotReachNativeOrGenerateAReceipt() = runTest {
        remote.fetched = bobWelcome.copy(packageRef = "wrong-ref")
        assertEquals(MlsInitialJoinOutcome.InvalidEnvelope,
            receiver.receive(fixture.conversation, fixture.bobDevice))
        remote.fetched = bobWelcome.copy(roster = bobWelcome.roster.dropLast(1))
        assertEquals(MlsInitialJoinOutcome.InvalidEnvelope,
            receiver.receive(fixture.conversation, fixture.bobDevice))
        remote.fetched = bobWelcome.copy(epoch = 2)
        assertEquals(MlsInitialJoinOutcome.InvalidEnvelope,
            receiver.receive(fixture.conversation, fixture.bobDevice))
        remote.fetched = bobWelcome.copy(senderId = fixture.bob)
        assertEquals(MlsInitialJoinOutcome.InvalidEnvelope,
            receiver.receive(fixture.conversation, fixture.bobDevice))
        remote.fetched = bobWelcome
        assertEquals(MlsInitialJoinOutcome.InvalidEnvelope,
            receiver.receive(fixture.conversation, fixture.tablet))
        assertEquals(0, native.acceptCalls)
        assertEquals(emptyList(), remote.acknowledgements)
    }

    @Test
    fun accountSwitchAfterNativeJoinNeverAcknowledgesForTheNewAccount() = runTest {
        remote.fetched = bobWelcome
        native.onAccept = { owner.userId.value = fixture.alice }
        assertEquals(MlsInitialJoinOutcome.SessionChanged,
            receiver.receive(fixture.conversation, fixture.bobDevice))
        assertEquals(emptyList(), remote.acknowledgements)
    }

    @Test
    fun failedChatDoesNotStarveLaterChatAndIsRetriedFromStartOnNextPass() = runTest {
        val failed = bobWelcome.copy(
            conversationId = "22222222-2222-2222-2222-222222222222", packageRef = "tampered",
        )
        val independent = bobWelcome.copy(
            conversationId = "11111111-1111-1111-1111-111111111111",
        )
        remote.inbox = listOf(failed, independent)
        val first = receiver.receiveInboxPage(fixture.bobDevice, limit = 1)
        assertEquals(MlsWelcomeInboxPage(
            acknowledged = 0, nextCreatedAt = failed.createdAt,
            nextConversationId = failed.conversationId, stoppedOn = MlsInitialJoinOutcome.InvalidEnvelope,
        ), first)
        assertEquals(emptyList(), remote.acknowledgements)

        assertEquals(MlsWelcomeInboxPage(
            acknowledged = 1, nextCreatedAt = independent.createdAt,
            nextConversationId = independent.conversationId,
        ), receiver.receiveInboxPage(
            fixture.bobDevice, first.nextCreatedAt, first.nextConversationId, limit = 1,
        ))
        assertEquals(1, native.acceptCalls)
        assertEquals(listOf(fixture.bobDevice), remote.acknowledgements)

        // Nothing persisted the cursor: a new foreground pass sees the bad Welcome again.
        assertEquals(MlsInitialJoinOutcome.InvalidEnvelope,
            receiver.receiveInboxPage(fixture.bobDevice, limit = 1).stoppedOn)
        assertEquals(1, remote.acknowledgements.size)
    }

    @Test
    fun failureInOneChatStillProcessesTheRestOfTheSamePage() = runTest {
        val failed = bobWelcome.copy(
            conversationId = "22222222-2222-2222-2222-222222222222", packageRef = "tampered",
        )
        val independent = bobWelcome.copy(conversationId = fixture.conversation)
        remote.inbox = listOf(failed, independent)
        assertEquals(MlsWelcomeInboxPage(
            acknowledged = 1, nextCreatedAt = independent.createdAt,
            nextConversationId = independent.conversationId, stoppedOn = MlsInitialJoinOutcome.InvalidEnvelope,
        ), receiver.receiveInboxPage(fixture.bobDevice, limit = 2))
        assertEquals(1, native.acceptCalls)
        assertEquals(listOf(fixture.bobDevice), remote.acknowledgements)
    }

    @Test
    fun unorderedOrDuplicatePageIsRejectedBeforeAnyNativeJoin() = runTest {
        remote.inbox = listOf(bobWelcome, bobWelcome)
        assertEquals(MlsWelcomeInboxPage(stoppedOn = MlsInitialJoinOutcome.InvalidEnvelope),
            receiver.receiveInboxPage(fixture.bobDevice, limit = 2))
        remote.inbox = listOf(
            bobWelcome.copy(conversationId = "00000000-0000-0000-0000-000000000000"),
            bobWelcome,
        )
        assertEquals(MlsWelcomeInboxPage(stoppedOn = MlsInitialJoinOutcome.InvalidEnvelope),
            receiver.receiveInboxPage(fixture.bobDevice, limit = 2))
        assertEquals(0, native.acceptCalls)
        assertEquals(emptyList(), remote.acknowledgements)
    }

    @Test
    fun accountSwitchDuringInboxJoinStopsBeforeAcknowledgingOrTryingAnotherChat() = runTest {
        remote.inbox = listOf(
            bobWelcome.copy(conversationId = "22222222-2222-2222-2222-222222222222"),
            bobWelcome,
        )
        native.onAccept = { owner.userId.value = fixture.alice }
        assertEquals(MlsWelcomeInboxPage(stoppedOn = MlsInitialJoinOutcome.SessionChanged),
            receiver.receiveInboxPage(fixture.bobDevice, limit = 2))
        assertEquals(1, native.acceptCalls)
        assertEquals(emptyList(), remote.acknowledgements)
    }

}
