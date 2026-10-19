@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.message.dto

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/** Keyset position: messages strictly older than ([createdAt], [id]) are requested. */
@Serializable
public data class MessageCursorDto(
    @Serializable(with = InstantIso8601Serializer::class)
    val createdAt: Instant,
    val id: String,
)
