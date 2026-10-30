@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message

import com.metoly.metochat.core.model.message.MessagePoll
import com.metoly.metochat.core.model.message.MessagePollOption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EncryptedPollTallyTest {
    private val poll = MessagePoll("Lunch?", multiple = false, options = listOf(
        MessagePollOption("a", "Pizza", votes = 42, selected = true),
        MessagePollOption("b", "Sushi", votes = 42),
    ))
    private val participants = setOf("alice", "bob")

    @Test
    fun latestValidBallotReplacesEarlierAndWithdrawalIsCounted() {
        val result = tallyEncryptedPoll(poll, listOf(
            AuthenticatedPollVote("alice", listOf("a")),
            AuthenticatedPollVote("bob", listOf("a")),
            AuthenticatedPollVote("alice", listOf("b")),
            AuthenticatedPollVote("bob", emptyList()),
        ), participants, "alice")!!
        assertEquals(listOf(0, 1), result.options.map { it.votes })
        assertEquals(listOf(false, true), result.options.map { it.selected })
    }

    @Test
    fun invalidBallotsCannotReplaceValidChoice() {
        val result = tallyEncryptedPoll(poll, listOf(
            AuthenticatedPollVote("alice", listOf("a")),
            AuthenticatedPollVote("alice", listOf("a", "b")),
            AuthenticatedPollVote("alice", listOf("b", "b")),
            AuthenticatedPollVote("alice", listOf("unknown")),
            AuthenticatedPollVote("mallory", listOf("b")),
        ), participants, "alice")!!
        assertEquals(listOf(1, 0), result.options.map { it.votes })
        assertEquals(listOf(true, false), result.options.map { it.selected })
    }

    @Test
    fun multipleChoiceAndViewerSelectionAreIndependent() {
        val result = tallyEncryptedPoll(poll.copy(multiple = true), listOf(
            AuthenticatedPollVote("alice", listOf("a", "b")),
            AuthenticatedPollVote("bob", listOf("b")),
        ), participants, "bob")!!
        assertEquals(listOf(1, 2), result.options.map { it.votes })
        assertEquals(listOf(false, true), result.options.map { it.selected })
    }

    @Test
    fun ambiguousPollAndUnknownViewerAreRefused() {
        assertNull(tallyEncryptedPoll(poll, emptyList(), participants, "mallory"))
        assertNull(tallyEncryptedPoll(poll.copy(options = listOf(poll.options[0], poll.options[0])), emptyList(), participants, "alice"))
    }
}
