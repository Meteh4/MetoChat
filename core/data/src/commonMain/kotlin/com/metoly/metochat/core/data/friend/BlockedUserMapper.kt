@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.friend

import com.metoly.metochat.core.model.friend.BlockedUser
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.friend.dto.BlockedUserDto

/** Network DTO → domain row of the blocked-accounts sheet (ADR 0029 §3, R-DC-7). */
internal fun BlockedUserDto.toDomain(): BlockedUser = BlockedUser(
    userId = UserId(userId),
    username = username,
    displayName = displayName?.trim()?.takeIf { it.isNotEmpty() },
    avatarUrl = avatarUrl?.trim()?.takeIf { it.isNotEmpty() },
    blockedAt = blockedAt,
)
