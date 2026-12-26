@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.conversation

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/**
 * Keyset position in the chat list: the conversations strictly after ([lastActivityAt], [id]) in
 * the list order (`pinned first, then coalesce(last_message_at, created_at) desc, id desc`).
 *
 * A pinned chat leads the list whatever its activity, so the position needs to know whether it sits
 * on a pinned row: a page continues inside that group, and the first unpinned page follows the last
 * pinned one (ADR 0032).
 *
 * A search answers in that same order, so its next page continues exactly where the previous one
 * ended whatever the device has stored (R-PAGE-8, R-PAGE-1).
 *
 * @property isPinned the last row of the page is pinned.
 */
@Serializable
public data class ConversationCursor(
    @Serializable(with = InstantIso8601Serializer::class)
    val lastActivityAt: Instant,
    val id: ConversationId,
    val isPinned: Boolean = false,
)
