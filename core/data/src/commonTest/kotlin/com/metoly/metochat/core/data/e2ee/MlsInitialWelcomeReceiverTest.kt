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
    fun offlineInboxPaginatesOnlySuccessfulNativeJoinsAndNeverSkipsAFailure() = runTest {
        remote.inbox = listOf(bobWelcome)
        assertEquals(MlsWelcomeInboxPage(
            acknowledged = 1, nextCreatedAt = bobWelcome.createdAt,
            nextConversationId = fixture.conversation,
        ), receiver.receiveInboxPage(fixture.bobDevice, limit = 1))
        remote.inbox = listOf(bobWelcome, bobWelcome.copy(packageRef = "tampered"))
        assertEquals(MlsWelcomeInboxPage(
            acknowledged = 1, stoppedOn = MlsInitialJoinOutcome.InvalidEnvelope,
        ), receiver.receiveInboxPage(fixture.bobDevice, limit = 2))
        assertEquals(2, native.acceptCalls)
        assertEquals(2, remote.acknowledgements.size)
    }
}
