@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.friend.dto

import kotlinx.serialization.Serializable

/** Keyset position in the friend list: friends strictly after ([sortKey], [userId]) are requested. */
@Serializable
public data class FriendCursorDto(
    val sortKey: String,
    val userId: String,
)
