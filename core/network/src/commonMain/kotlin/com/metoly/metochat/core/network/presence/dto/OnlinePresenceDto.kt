@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.presence.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** State each client tracks on the `online-users` Presence channel. */
@Serializable
public data class OnlinePresenceDto(
    @SerialName("user_id") val userId: String,
)
