@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.conversation.dto

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/**
 * Keyset position in the chat list: conversations strictly after ([lastActivityAt], [id]) in the
 * list order (`pinned first, then coalesce(last_message_at, created_at) desc, id desc`) are
 * requested.
 *
 * @property pinned the conversation the cursor points at is pinned; the server keeps paging inside
 *   the pinned group until it is done with it (ADR 0032).
 */
@Serializable
public data class ConversationCursorDto(
    @Serializable(with = InstantIso8601Serializer::class)
    val lastActivityAt: Instant,
    val id: String,
    val pinned: Boolean = false,
)
