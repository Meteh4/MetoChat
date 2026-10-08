package com.metoly.metochat.core.model.conversation

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import com.metoly.metochat.core.model.user.UserProfile
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/**
 * A direct conversation as shown in the chat list.
 *
 * @property peer the other participant.
 * @property lastActivityAt time of the last message, or the creation time for a new chat.
 */
@Serializable
public data class ConversationPreview(
    val id: ConversationId,
    val peer: UserProfile,
    @Serializable(with = InstantIso8601Serializer::class)
    val lastActivityAt: Instant,
)
