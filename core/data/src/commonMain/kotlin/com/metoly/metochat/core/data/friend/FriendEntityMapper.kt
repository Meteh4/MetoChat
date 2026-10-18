@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.friend

import com.metoly.metochat.core.data.local.instantOfEpochMicros
import com.metoly.metochat.core.data.local.toEpochMicros
import com.metoly.metochat.core.data.paging.NameKey
import com.metoly.metochat.core.data.paging.TimeKey
import com.metoly.metochat.core.database.entity.FriendEntity
import com.metoly.metochat.core.database.entity.FriendRequestEntity
import com.metoly.metochat.core.model.friend.FriendCursor
import com.metoly.metochat.core.model.friend.FriendRequest
import com.metoly.metochat.core.model.friend.FriendRequestId
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.network.friend.dto.FriendCursorDto
import com.metoly.metochat.core.network.friend.dto.FriendDto
import com.metoly.metochat.core.network.friend.dto.FriendRequestCursorDto
import com.metoly.metochat.core.network.friend.dto.FriendRequestDto

/** The sort key is computed by the server (`profile_sort_key`), so both sides order alike. */
internal fun FriendDto.toEntity(): FriendEntity = FriendEntity(
    userId = userId,
    sortKey = sortKey,
    username = username,
    displayName = displayName,
    avatarUrl = avatarUrl,
)

internal fun FriendDto.toDomain(): UserProfile = UserProfile(
    id = UserId(userId),
    username = username,
    displayName = displayName,
    avatarUrl = avatarUrl,
)

internal fun FriendEntity.toDomain(): UserProfile = UserProfile(
    id = UserId(userId),
    username = username,
    displayName = displayName,
    avatarUrl = avatarUrl,
)

internal fun FriendEntity.nameKey(): NameKey = NameKey(sortKey, userId)

internal fun NameKey.toFriendCursor(): FriendCursorDto = FriendCursorDto(sortKey = sortKey, userId = id)

internal fun FriendCursor.toCursorDto(): FriendCursorDto = FriendCursorDto(sortKey = sortKey, userId = userId.value)

internal fun FriendRequestDto.toEntity(): FriendRequestEntity = FriendRequestEntity(
    id = requestId,
    sentAtMicros = sentAt.toEpochMicros(),
    requesterId = userId,
    requesterUsername = username,
    requesterDisplayName = displayName,
    requesterAvatarUrl = avatarUrl,
)

internal fun FriendRequestEntity.toDomain(): FriendRequest = FriendRequest(
    id = FriendRequestId(id),
    requester = UserProfile(
        id = UserId(requesterId),
        username = requesterUsername,
        displayName = requesterDisplayName,
        avatarUrl = requesterAvatarUrl,
    ),
    sentAt = instantOfEpochMicros(sentAtMicros),
)

internal fun FriendRequestEntity.timeKey(): TimeKey = TimeKey(sentAtMicros, id)

internal fun TimeKey.toFriendRequestCursor(): FriendRequestCursorDto =
    FriendRequestCursorDto(sentAt = instantOfEpochMicros(micros), requestId = id)
