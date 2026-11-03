@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.network.e2ee.MlsConversationStateDto
import com.metoly.metochat.core.network.e2ee.MlsWireRecipientDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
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
    private val policy = MlsSendPolicy(native, remote, owner)

    private fun setup(checked: List<Boolean> = listOf(false, false, false)) {
        val roster = listOf(aliceRow, bobPhone, bobTablet)
        native.localSnapshot = MlsNativeComparisonSnapshot(group, 2, 3, own, roster, checked)
        remote.current = MlsConversationStateDto(true, group, 2, 3, roster)
    }

    private fun messages(scope: kotlinx.coroutines.CoroutineScope) = MlsApplicationMessages(
        native = native, remote = remote,
        delivery = MlsApplicationDelivery(native, remote, owner, policy::canSend),
        owner = owner, applicationScope = scope, verifiedForSend = policy::canSend,
        verifiedAgainstState = policy::matchesLiveState,
    )

    @Test
    fun untouchedDeviceCodesAllowEncryptedSendOnlyForTheOwnerAndCurrentLiveTree() = runTest {
        setup()
        assertTrue(native.localSnapshot!!.checked.none { it }, "no code was compared")
        assertTrue(policy.canSend(alice, chat), "no QR or verification click is required")
        assertFalse(policy.canSend(bob, chat), "another owner cannot reuse this native session")
        assertTrue(native.localSnapshot!!.checked.none { it }, "sending does not forge verification receipts")
    }

    @Test
    fun activatedSingletonCanSendButPendingOrChangedSuccessorCannot() = runTest {
        val onlyMe = listOf(aliceRow)
        native.localSnapshot = MlsNativeComparisonSnapshot(group, 3, 4, own, onlyMe, listOf(false))
        remote.current = MlsConversationStateDto(true, group, 3, 4, onlyMe)
        assertEquals(MlsComparisonStatus(0, 0),
            MlsDeviceRosterComparison.compare(alice, native.localSnapshot!!, remote.current!!))
        assertTrue(policy.canSend(alice, chat))
        remote.current = remote.current?.copy(transitionPending = true)
        assertFalse(policy.canSend(alice, chat), "a pending re-add must pause sends")
        remote.current = remote.current?.copy(transitionPending = false, roster = onlyMe + bobPhone)
        assertFalse(policy.canSend(alice, chat), "an added member needs a native MLS Commit")
    }

    @Test
    fun anUncomparedSiblingIsIncludedAndAChangedTreeStillBlocks() = runTest {
        setup()
        val ownTablet = MlsWireRecipientDto(alice, 1, "alice-tablet-02", "key-four",
            "metochat:mls:v1:$alice:alice-tablet-02")
        val roster = listOf(aliceRow, ownTablet, bobPhone)
        native.localSnapshot = MlsNativeComparisonSnapshot(group, 2, 3, own, roster,
            listOf(false, false, false))
        remote.current = MlsConversationStateDto(true, group, 2, 3, roster)
        assertTrue(policy.canSend(alice, chat), "another installation must receive without manual pairing")
        remote.current = remote.current?.copy(roster = roster + bobTablet)
        assertFalse(policy.canSend(alice, chat), "a new installation requires an actual MLS Commit")
        native.localSnapshot = native.localSnapshot?.copy(roster = roster + bobTablet,
            checked = listOf(false, false, false, false))
        assertTrue(policy.canSend(alice, chat), "the signed native tree must include the new installation")
        remote.current = remote.current?.copy(transitionPending = true)
        assertFalse(policy.canSend(alice, chat), "a pending server Commit prevents sending")
    }

    @Test
    fun unsignedSubstitutionMissingSiblingAndNoncanonicalOrderNeverPass() = runTest {
        setup()
        remote.current = remote.current?.copy(roster = listOf(aliceRow, bobPhone))
        assertFalse(policy.canSend(alice, chat), "the relay cannot omit a tablet")
        setup()
        remote.current = remote.current?.copy(roster = remote.current!!.roster.reversed())
        assertFalse(policy.canSend(alice, chat), "a server-only reorder strands a native wire")
        setup()
        remote.current = remote.current?.copy(roster = listOf(aliceRow, bobPhone,
            bobTablet.copy(signatureKey = "substituted-signer")))
        assertFalse(policy.canSend(alice, chat), "a substituted signer is not in the signed tree")
        setup()
        native.localSnapshot = native.localSnapshot?.copy(checked = listOf(true, false, false))
        assertFalse(policy.canSend(alice, chat), "the own installation cannot self-approve")
    }

    @Test
    fun staleEpochUnavailableStoreAndMidFlightAccountSwitchStopThePolicy() = runTest {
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
        assertFalse(policy.canSend(alice, chat), "an old account cannot reuse a suspended state read")
        owner.userId.value = alice
        remote.onState = {}
    }

    @Test
    fun newTextRatchetCanCommitWithoutComparingAnyDeviceCode() = runTest {
        setup()
        val result = messages(backgroundScope).sendText(chat,
            "44444444-4444-4444-4444-444444444444", "encrypted without a code")
        assertIs<MlsTextSendOutcome.Confirmed>(result)
        assertEquals(1, native.prepareCalls)
        assertEquals(1, remote.sent.size)
        assertEquals(remote.current!!.roster, remote.sent.single().roster)
        assertTrue(native.localSnapshot!!.checked.none { it })
    }

    @Test
    fun secondRelayStateDriftStopsANewRatchetBeforeNativePreparation() = runTest {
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
        assertEquals(MlsTextSendOutcome.Failed(MessageError.VerificationRequired),
            messages(backgroundScope).sendText(chat, "44444444-4444-4444-4444-444444444444",
                "stop before the ratchet"))
        assertEquals(2, stateReads)
        assertEquals(0, native.prepareCalls)
        assertEquals(emptyList(), remote.sent)
    }

    @Test
    fun mediaPreflightRequiresTheSameLiveTreeBeforeAnyUploadButNotACode() = runTest {
        setup()
        val messages = messages(backgroundScope)
        assertEquals(null, messages.preflightMediaUpload(chat,
            "44444444-4444-4444-4444-444444444444"))
        remote.current = remote.current?.copy(roster = listOf(aliceRow, bobPhone))
        assertEquals(MessageError.VerificationRequired, messages.preflightMediaUpload(chat,
            "44444444-4444-4444-4444-444444444444"))
        setup()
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
