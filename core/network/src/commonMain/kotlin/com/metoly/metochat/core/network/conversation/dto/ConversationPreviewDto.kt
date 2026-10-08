package com.metoly.metochat.core.network.conversation.dto

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import kotlin.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Row returned by the `get_my_conversations()` RPC. */
@Serializable
public data class ConversationPreviewDto(
    @SerialName("conversation_id") val conversationId: String,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("created_at") val createdAt: Instant,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("last_message_at") val lastMessageAt: Instant? = null,
    @SerialName("peer_id") val peerId: String,
    @SerialName("peer_username") val peerUsername: String,
    @SerialName("peer_display_name") val peerDisplayName: String? = null,
    @SerialName("peer_avatar_url") val peerAvatarUrl: String? = null,
)
