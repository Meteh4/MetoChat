@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import kotlinx.serialization.Serializable

/**
 * A poll: a question with its options. A message of kind [MessageKind.Poll]; its body is the
 * question.
 *
 * @property multiple whether one voter may choose several options.
 */
@Serializable
public data class MessagePoll(
    val question: String,
    val multiple: Boolean,
    val options: List<MessagePollOption>,
    /** False when encrypted ballots could not be loaded or authenticated. */
    val votesAvailable: Boolean = true,
)

/**
 * One option of a [MessagePoll].
 *
 * @property votes how many participants chose it.
 * @property selected whether the signed-in user chose it.
 */
@Serializable
public data class MessagePollOption(
    val id: String,
    val text: String,
    val votes: Int = 0,
    val selected: Boolean = false,
)
