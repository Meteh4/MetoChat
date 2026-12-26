@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.message.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Client-to-client Broadcast payload of the `typing` event on a conversation topic. */
@Serializable
public data class TypingEventDto(
    @SerialName("user_id") val userId: String,
    @SerialName("is_typing") val isTyping: Boolean,
)
