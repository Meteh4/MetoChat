@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message

import com.metoly.metochat.core.model.message.MessagePoll
import com.metoly.metochat.core.model.message.MessagePollOption
import kotlin.test.Test
import kotlin.test.assertEquals

class PollVotingTest {

    private val poll = MessagePoll(
        question = "Lunch?",
        multiple = false,
        options = listOf(
            MessagePollOption(id = "pizza", text = "Pizza", votes = 2, selected = true),
            MessagePollOption(id = "sushi", text = "Sushi", votes = 1),
            MessagePollOption(id = "salad", text = "Salad"),
        ),
    )

    @Test
    fun changingTheChoiceMovesOneVote() {
        val voted = poll.withVotes(listOf("sushi"))

        assertEquals(listOf(1, 2, 0), voted.options.map { it.votes })
        assertEquals(listOf(false, true, false), voted.options.map { it.selected })
    }

    @Test
    fun withdrawingTakesTheVoteBack() {
        val withdrawn = poll.withVotes(emptyList())

        assertEquals(listOf(1, 1, 0), withdrawn.options.map { it.votes })
        assertEquals(listOf(false, false, false), withdrawn.options.map { it.selected })
    }

    @Test
    fun repeatingTheChoiceChangesNothing() {
        assertEquals(poll, poll.withVotes(listOf("pizza")))
    }

    @Test
    fun severalChoicesCountEachOnce() {
        val voted = poll.copy(multiple = true).withVotes(listOf("pizza", "salad"))

        assertEquals(listOf(2, 1, 1), voted.options.map { it.votes })
        assertEquals(listOf(true, false, true), voted.options.map { it.selected })
    }

    @Test
    fun staleCountsNeverGoBelowZero() {
        val stale = poll.copy(options = poll.options.map { it.copy(votes = 0) })

        assertEquals(listOf(0, 1, 0), stale.withVotes(listOf("sushi")).options.map { it.votes })
    }
}
