@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.message.dto

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import kotlin.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Result of `get_message_changes`: what changed in a conversation after a point in time.
 *
 * @property messages changed messages the user can see (edited, deleted for everyone, reactions,
 *   a quoted message changed), oldest change first.
 * @property removedIds messages the user deleted for themselves (on any device).
 * @property clearedAt every message sent at or before this instant was deleted for the user
 *   ("delete chat").
 * @property hasMore more changes follow: ask again from [nextSince].
 * @property nextSince where the next call continues (the database time when nothing more follows).
 */
@Serializable
public data class MessageChangesDto(
    @SerialName("messages") val messages: List<MessageDto> = emptyList(),
    @SerialName("removed_ids") val removedIds: List<String> = emptyList(),
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("cleared_at") val clearedAt: Instant? = null,
    @SerialName("has_more") val hasMore: Boolean = false,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("next_since") val nextSince: Instant,
)
