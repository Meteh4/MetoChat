@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.message.dto

import kotlinx.serialization.Serializable

/**
 * Arguments of `create_poll`.
 *
 * @property options the option texts, in order; 2..10 distinct, non-blank.
 * @property multiple whether one voter may choose several options.
 */
@Serializable
public data class CreatePollRequestDto(
    val question: String,
    val options: List<String>,
    val multiple: Boolean,
    val replyToId: String? = null,
)
