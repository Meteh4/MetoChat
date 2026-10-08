package com.metoly.metochat.core.network.message.dto

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import kotlin.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A row of `public.messages`, as returned by `get_messages` and `send_message`. */
@Serializable
public data class MessageDto(
    @SerialName("id") val id: String,
    @SerialName("conversation_id") val conversationId: String,
    @SerialName("sender_id") val senderId: String,
    @SerialName("client_id") val clientId: String,
    @SerialName("body") val body: String,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("created_at") val createdAt: Instant,
)
