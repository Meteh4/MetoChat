@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.conversation.dto

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/**
 * Keyset position in the chat list: conversations strictly after ([lastActivityAt], [id]) in the
 * list order (`coalesce(last_message_at, created_at) desc, id desc`) are requested.
 */
@Serializable
public data class ConversationCursorDto(
    @Serializable(with = InstantIso8601Serializer::class)
    val lastActivityAt: Instant,
    val id: String,
)
