@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.domain.validation.MessageDraftValidator
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessagePoll
import com.metoly.metochat.core.model.message.MessagePollOption
import kotlin.uuid.Uuid

/** A poll's option IDs are derived from its *encrypted, client-bound* message ID. The relay never
 * creates options or sees votes. Re-preparing the same intent uses the same IDs, including after an
 * uncertain acknowledgment; options cannot be swapped between polls or forged by a relay row. */
internal object MlsPollContent {
    fun fromDraft(draft: MessageDraft.Poll, clientId: String): MessageContent.Poll? {
        if (!canonicalUuid(clientId)) return null
        val normalized = MessageDraftValidator.normalize(draft) as MessageDraft.Poll
        if (MessageDraftValidator.validate(normalized) != null) return null
        return MessageContent.Poll(MessagePoll(
            question = normalized.question,
            multiple = normalized.multiple,
            options = normalized.options.mapIndexed { index, text ->
                MessagePollOption(id = "$clientId/$index", text = text)
            },
            // This is an immutable wire body, not a claim about how many vote events exist.
            votesAvailable = false,
        ))
    }

    /** Strictly validate received poll bytes, including zero counts and the bound option order.
     * Display counts are computed only from authenticated history, never copied from a sender. */
    fun valid(content: MessageContent.Poll, clientId: String): Boolean {
        if (!canonicalUuid(clientId) || content.poll.votesAvailable) return false
        val poll = content.poll
        if (poll.options.any { it.votes != 0 || it.selected }) return false
        val draft = MessageDraft.Poll(poll.question, poll.options.map { it.text }, poll.multiple)
        if (draft != MessageDraftValidator.normalize(draft) ||
            MessageDraftValidator.validate(draft) != null
        ) return false
        return poll.options.withIndex().all { (index, option) ->
            option.id == "$clientId/$index"
        }
    }

    /** An empty list withdraws all of this account's votes. Reorder a tap's selection into the
     * poll's canonical option order; an invalid/duplicate/cross-poll choice must never be sealed. */
    fun canonicalChoices(poll: MessagePoll, optionIds: List<String>): List<String>? {
        if (optionIds.size > MessageLimits.MAX_POLL_OPTIONS ||
            optionIds.size != optionIds.distinct().size ||
            (!poll.multiple && optionIds.size > 1)
        ) return null
        val known = poll.options.map { it.id }
        if (optionIds.any { it !in known }) return null
        return known.filter { it in optionIds }
    }

    /** Bound-enough to reject oversized or malformed events before they enter the MLS timeline;
     * the target poll and its actual options are checked separately against native history. */
    fun validVoteEnvelope(content: MessageContent.PollVote): Boolean =
        content.optionIds.size <= MessageLimits.MAX_POLL_OPTIONS &&
            content.optionIds.size == content.optionIds.distinct().size &&
            content.optionIds.all { id ->
                val slash = id.lastIndexOf('/')
                slash == 36 && id.length == 38 && id[37] in '0'..'9' &&
                    canonicalUuid(id.substring(0, slash))
            }

    private fun canonicalUuid(value: String): Boolean =
        runCatching { Uuid.parse(value).toString() == value }.getOrDefault(false)
}
