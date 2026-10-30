@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class GroupPollBallotTest {

    private val pollId = "0b8f2c1e-1111-4222-8333-944455556666"
    private val voter = "3d0398f2-6721-4e1d-9d8c-5b6d77d3cb8d"

    @Test
    fun aBallotRoundTripsForItsPollAndVoter() {
        val payload = GroupPollBallot.encode(pollId, voter, listOf("a", "c"))
            ?: error("the ballot could not be encoded")
        assertEquals(listOf("a", "c"), GroupPollBallot.decode(payload, pollId, voter))
    }

    @Test
    fun aWithdrawalRoundTripsAsAnEmptyChoiceSet() {
        val payload = GroupPollBallot.encode(pollId, voter, emptyList()) ?: error("a withdrawal must encode")
        assertEquals(emptyList(), GroupPollBallot.decode(payload, pollId, voter))
    }

    @Test
    fun theSealedLengthDoesNotSayHowManyOptionsWerePicked() {
        val one = GroupPollBallot.encode(pollId, voter, listOf("a")) ?: error("one option must encode")
        val all = GroupPollBallot.encode(pollId, voter, listOf("a", "b", "c", "d")) ?: error("four options must encode")
        val none = GroupPollBallot.encode(pollId, voter, emptyList()) ?: error("a withdrawal must encode")
        assertEquals(one.size, all.size)
        assertEquals(one.size, none.size)
    }

    @Test
    fun aBallotOfAnotherPollOrVoterIsRefused() {
        val payload = GroupPollBallot.encode(pollId, voter, listOf("a")) ?: error("the ballot must encode")
        assertNull(GroupPollBallot.decode(payload, "another-poll", voter))
        assertNull(GroupPollBallot.decode(payload, pollId, "another-voter"))
    }

    @Test
    fun malformedBallotsAreRefusedInsteadOfThrown() {
        assertNull(GroupPollBallot.decode(ByteArray(0), pollId, voter))
        assertNull(GroupPollBallot.decode("not a ballot".encodeToByteArray(), pollId, voter))
        // A payload that was not padded to the sealed size never came from `encode`.
        assertNull(GroupPollBallot.decode(ByteArray(32) { ' '.code.toByte() }, pollId, voter))
    }

    @Test
    fun impossibleBallotsAreNotEncoded() {
        assertNull(GroupPollBallot.encode("", voter, listOf("a")))
        assertNull(GroupPollBallot.encode(pollId, voter, listOf("a", "a")))
        assertNull(GroupPollBallot.encode(pollId, voter, List(11) { "option-$it" }))
    }

    @Test
    fun aBallotIsBoundToItsPollByAStableClientId() {
        assertEquals(GroupPollBallot.clientId(pollId), GroupPollBallot.clientId(pollId))
        assertNotEquals(GroupPollBallot.clientId(pollId), GroupPollBallot.clientId("another-poll"))
    }
}
