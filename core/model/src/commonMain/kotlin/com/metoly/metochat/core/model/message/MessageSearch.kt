@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/**
 * Keyset position in a message search: the matches strictly older than ([sentAt], [messageId]).
 *
 * Messages are ordered by (`created_at`, `id`), so a page of a search continues exactly where the
 * previous one ended — the same order the conversation itself is read in (R-PAGE-1, R-PAGE-3).
 */
@Serializable
public data class MessageCursor(
    @Serializable(with = InstantIso8601Serializer::class)
    val sentAt: Instant,
    val messageId: MessageId,
)
