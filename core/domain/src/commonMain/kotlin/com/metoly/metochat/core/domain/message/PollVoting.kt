@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message

import com.metoly.metochat.core.model.message.MessagePoll

/**
 * This poll as it looks once the signed-in user's choices are [optionIds]: their earlier
 * choices are taken back and the new ones counted, so every option's votes move by at most one.
 *
 * Legacy polls may use this for a temporary local preview before `vote_poll` confirms. MLS
 * polls do NOT call `vote_poll` or trust optimistic counts: they reconstruct each account's latest
 * complete ballot from authenticated native history. An empty [optionIds] withdraws the vote.
 */
public fun MessagePoll.withVotes(optionIds: Collection<String>): MessagePoll {
    val chosen = optionIds.toSet()
    return copy(
        options = options.map { option ->
            val selected = option.id in chosen
            val delta = when {
                selected == option.selected -> 0
                selected -> 1
                else -> -1
            }
            option.copy(votes = (option.votes + delta).coerceAtLeast(0), selected = selected)
        },
    )
}
