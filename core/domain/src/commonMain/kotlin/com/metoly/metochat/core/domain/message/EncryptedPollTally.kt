@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message

import com.metoly.metochat.core.model.message.MessagePoll

/**
 * A vote whose sender and poll binding have already been authenticated after decryption.
 * This type does not authenticate a vote by itself; callers must never construct it from
 * unauthenticated server metadata or use it across conversations or polls.
 */
public data class AuthenticatedPollVote(
    val voterId: String,
    val optionIds: List<String>,
)

/**
 * Derives results locally from a complete, authenticated, oldest-to-newest vote history.
 * Each participant's last valid ballot replaces their previous ballot; an empty ballot withdraws it.
 * Invalid ballots do not erase an earlier valid ballot. Existing counts in [poll] are ignored.
 *
 * The caller must verify the encrypted vote's sender, conversation and poll binding, obtain the
 * complete ordered history, and only then call this function. Otherwise the result is not a
 * trustworthy tally. Returns null for a malformed poll or an unknown viewer.
 */
public fun tallyEncryptedPoll(
    poll: MessagePoll,
    votes: List<AuthenticatedPollVote>,
    participantIds: Set<String>,
    viewerId: String,
): MessagePoll? {
    val optionIds = poll.options.map { it.id }
    val validOptions = optionIds.toSet()
    if (viewerId !in participantIds || optionIds.size < 2 || optionIds.any { it.isBlank() } ||
        validOptions.size != optionIds.size
    ) return null

    val ballots = mutableMapOf<String, Set<String>>()
    for (vote in votes) {
        val selected = vote.optionIds.toSet()
        if (vote.voterId !in participantIds || selected.size != vote.optionIds.size ||
            selected.any { it !in validOptions } || (!poll.multiple && selected.size > 1)
        ) continue
        ballots[vote.voterId] = selected
    }
    val viewerBallot = ballots[viewerId].orEmpty()
    return poll.copy(options = poll.options.map { option ->
        option.copy(
            votes = ballots.values.count { option.id in it },
            selected = option.id in viewerBallot,
        )
    })
}
