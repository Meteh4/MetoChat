package com.metoly.metochat.core.model.conversation

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import com.metoly.metochat.core.model.user.UserProfile
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/**
 * A direct conversation of the signed-in user.
 *
 * @property peer the other participant.
 * @property lastActivityAt time of the last message, or the creation time for a new chat.
 * @property lastMessage the newest message, `null` while the chat is empty.
 * @property unreadCount messages from the peer the signed-in user has not seen (capped at 100).
 * @property peerLastReadAt every message sent at or before this instant has been seen by the peer.
 */
@Serializable
public data class ConversationPreview(
    val id: ConversationId,
    val peer: UserProfile,
    @Serializable(with = InstantIso8601Serializer::class)
    val lastActivityAt: Instant,
    val lastMessage: LastMessagePreview? = null,
    val unreadCount: Int = 0,
    @Serializable(with = InstantIso8601Serializer::class)
    val peerLastReadAt: Instant? = null,
)
