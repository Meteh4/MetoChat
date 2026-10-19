@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import com.metoly.metochat.core.model.user.UserId
import kotlinx.serialization.Serializable

/** An emoji reaction of [userId] to a message; one per user and message. */
@Serializable
public data class MessageReaction(
    val userId: UserId,
    val emoji: String,
)
