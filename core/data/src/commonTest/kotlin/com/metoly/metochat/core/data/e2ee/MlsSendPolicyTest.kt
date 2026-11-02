@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.network.e2ee.MlsConversationStateDto
import com.metoly.metochat.core.network.e2ee.MlsWireRecipientDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest

/** Synthetic coordinator fixtures only; these do not exercise OpenMLS or a real device vault. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class MlsSendPolicyTest {
    private val alice = "11111111-1111-1111-1111-111111111111"
    private val bob = "22222222-2222-2222-2222-222222222222"
    private val chat = "33333333-3333-3333-3333-333333333333"
    private val group = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
    private val own = "alice-phone-01"
    private val aliceRow = MlsWireRecipientDto(alice, 1, own, "key-one", "metochat:mls:v1:$alice:$own")
    private val bobPhone = MlsWireRecipientDto(bob, 2, "bob-phone-01", "key-two",
        "metochat:mls:v1:$bob:bob-phone-01")
    private val bobTablet = MlsWireRecipientDto(bob, 2, "bob-tablet-02", "key-three",
        "metochat:mls:v1:$bob:bob-tablet-02")
    private val owner = FakeLocalDataOwner(alice)
    private val native = FakeMlsApplicationStore(alice, own, group)
    private val remote = FakeMlsApplicationRemote(alice, group)
    private var independent = false
    private var checks = 0
    private val policy = MlsSendPolicy(native, remote, owner) { user, conversation ->
        checks++
        independent && user == alice && conversation == chat
    }

    private fun setup(checked: List<Boolean> = listOf(false, true, true)) {
        val roster = listOf(aliceRow, bobPhone, bobTablet)
        native.localSnapshot = MlsNativeComparisonSnapshot(group, 2, 3, own, roster, checked)
        remote.current = MlsConversationStateDto(true, group, 2, 3, roster)
    }

    @Test
    fun primaryIndependentPolicyNeverOpensFromLocalReceiptsOrServerStateAlone() = runTest {
        setup()
        assertFalse(policy.canSend(alice, chat))
        assertEquals(1, checks, "a local complete roster cannot bypass the primary verification gate")
        assertFalse(policy.canSend(bob, chat), "another owner cannot reuse this native session")
    }

    @Test
    fun everySiblingDeviceMustBeLocallyCheckedAgainstTheExactLiveTree() = runTest {
        independent = true // Test-only: the production native adapter remains false.
        setup(listOf(false, true, false))
        assertFalse(policy.canSend(alice, chat))
        native.localSnapshot = native.localSnapshot?.copy(checked = listOf(false, true, true))
        assertTrue(policy.canSend(alice, chat))
        assertTrue(checks >= 4, "trust is re-read after the network response")
        remote.current = remote.current?.copy(transitionPending = true)
        assertFalse(policy.canSend(alice, chat), "a pending server Commit stops an otherwise complete roster")
        setup()
        native.localSnapshot = native.localSnapshot?.copy(checked = listOf(true, true, true))
        assertFalse(policy.canSend(alice, chat), "the current installation cannot self-approve")
        setup()
        remote.current = remote.current?.copy(roster = listOf(aliceRow, bobPhone))
        assertFalse(policy.canSend(alice, chat), "the relay cannot omit a tablet")
        setup()
        remote.current = remote.current?.copy(roster = remote.current!!.roster.reversed())
        assertFalse(policy.canSend(alice, chat), "a noncanonical order cannot strand a prepared wire")
        setup()
        remote.current = remote.current?.copy(roster = listOf(aliceRow, bobPhone,
            bobTablet.copy(signatureKey = "substituted-signer")))
        assertFalse(policy.canSend(alice, chat), "a signer change cannot inherit an old check")
    }

    @Test
    fun anotherInstallationOfTheOwnerIsAlsoAnUnverifiedRecipientUntilChecked() = runTest {
        independent = true
        val ownTablet = MlsWireRecipientDto(alice, 1, "alice-tablet-02", "key-four",
            "metochat:mls:v1:$alice:alice-tablet-02")
        val roster = listOf(aliceRow, ownTablet, bobPhone)
        native.localSnapshot = MlsNativeComparisonSnapshot(group, 2, 3, own, roster,
            listOf(false, false, true))
        remote.current = MlsConversationStateDto(true, group, 2, 3, roster)
        assertFalse(policy.canSend(alice, chat), "the other device of the same owner is not self")
        native.localSnapshot = native.localSnapshot?.copy(checked = listOf(false, true, true))
        assertTrue(policy.canSend(alice, chat))
    }

    @Test
    fun staleEpochMissingStoreAndMidFlightAccountOrTrustChangesStopThePolicy() = runTest {
        independent = true
        setup()
        remote.current = remote.current?.copy(epoch = 3)
        assertFalse(policy.canSend(alice, chat))
        setup()
        remote.current = null
        assertFalse(policy.canSend(alice, chat))
        setup()
        native.localSnapshot = null
        assertFalse(policy.canSend(alice, chat))
        setup()
        remote.onState = { owner.userId.value = bob }
        assertFalse(policy.canSend(alice, chat), "a relay response from an old account is not authorization")
        owner.userId.value = alice
        remote.onState = { independent = false }
        assertFalse(policy.canSend(alice, chat), "a receipt withdrawn during the relay call is refused")
    }

    @Test
    fun newTextRatchetIsNotPreparedWhenOneSiblingOrRelaySignerDisagrees() = runTest {
        independent = true // Synthetic policy callback, never the shipping adapter.
        setup(listOf(false, true, false))
        val messages = MlsApplicationMessages(
            native = native, remote = remote,
            delivery = MlsApplicationDelivery(native, remote, owner, policy::canSend),
            owner = owner, applicationScope = backgroundScope, verifiedForSend = policy::canSend,
            verifiedAgainstState = policy::matchesLiveState,
        )
        val client = "44444444-4444-4444-4444-444444444444"
        assertEquals(MlsTextSendOutcome.Failed(MessageError.VerificationRequired),
            messages.sendText(chat, client, "never encrypt with an unchecked tablet"))
        assertEquals(0, native.prepareCalls)
        native.localSnapshot = native.localSnapshot?.copy(checked = listOf(false, true, true))
        remote.current = remote.current?.copy(roster = listOf(aliceRow, bobPhone,
            bobTablet.copy(signatureKey = "substituted-signer")))
        assertEquals(MlsTextSendOutcome.Failed(MessageError.VerificationRequired),
            messages.sendText(chat, client, "never encrypt under a replaced signer"))
        assertEquals(0, native.prepareCalls)
        assertEquals(emptyList(), remote.sent)
    }

    @Test
    fun secondRelayStateDriftStopsANewRatchetBeforeNativePreparation() = runTest {
        independent = true
        setup()
        var stateReads = 0
        remote.onState = {
            stateReads++
            if (stateReads == 1) remote.current = remote.current?.copy(
                roster = remote.current!!.roster.map { member ->
                    if (member.deviceId == bobTablet.deviceId) member.copy(signatureKey = "replacement")
                    else member
                })
        }
        val messages = MlsApplicationMessages(
            native = native, remote = remote,
            delivery = MlsApplicationDelivery(native, remote, owner, policy::canSend),
            owner = owner, applicationScope = backgroundScope, verifiedForSend = policy::canSend,
            verifiedAgainstState = policy::matchesLiveState,
        )
        assertEquals(MlsTextSendOutcome.Failed(MessageError.VerificationRequired),
            messages.sendText(chat, "44444444-4444-4444-4444-444444444444", "stop before the ratchet"))
        assertEquals(2, stateReads)
        assertEquals(0, native.prepareCalls)
        assertEquals(emptyList(), remote.sent)
    }

    @Test
    fun mediaPreflightUsesTheSameFailClosedPolicyBeforeAnyUpload() = runTest {
        setup()
        val messages = MlsApplicationMessages(
            native = native, remote = remote,
            delivery = MlsApplicationDelivery(native, remote, owner, policy::canSend),
            owner = owner, applicationScope = backgroundScope, verifiedForSend = policy::canSend,
            verifiedAgainstState = policy::matchesLiveState,
        )
        assertEquals(MessageError.VerificationRequired, messages.preflightMediaUpload(chat,
            "44444444-4444-4444-4444-444444444444"))
        assertEquals(0, native.prepareCalls)
        independent = true // A synthetic callback; product is still disabled.
        native.localSnapshot = native.localSnapshot?.copy(checked = listOf(false, true, false))
        assertEquals(MessageError.VerificationRequired, messages.preflightMediaUpload(chat,
            "44444444-4444-4444-4444-444444444444"))
        native.localSnapshot = native.localSnapshot?.copy(checked = listOf(false, true, true))
        assertEquals(null, messages.preflightMediaUpload(chat,
            "44444444-4444-4444-4444-444444444444"))
        var stateReads = 0
        remote.onState = {
            stateReads++
            if (stateReads == 1) remote.current = remote.current?.copy(
                roster = remote.current!!.roster.dropLast(1))
        }
        assertEquals(MessageError.VerificationRequired, messages.preflightMediaUpload(chat,
            "44444444-4444-4444-4444-444444444444"))
        assertEquals(2, stateReads, "the state read immediately before upload is also checked")
        assertEquals(0, native.prepareCalls)
        assertEquals(emptyList(), remote.sent)
    }
}
