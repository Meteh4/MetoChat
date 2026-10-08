package com.metoly.metochat.core.data.friend

import com.metoly.metochat.core.model.friend.FriendRequest
import com.metoly.metochat.core.model.friend.FriendRequestId
import com.metoly.metochat.core.model.friend.FriendRequestOutcome
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.network.friend.dto.FriendDto
import com.metoly.metochat.core.network.friend.dto.FriendRequestDto
import com.metoly.metochat.core.network.friend.dto.FriendshipStatusDto

internal fun FriendDto.toDomain(): UserProfile = UserProfile(
    id = UserId(userId),
    username = username,
    displayName = displayName,
    avatarUrl = avatarUrl,
)

internal fun FriendRequestDto.toDomain(): FriendRequest = FriendRequest(
    id = FriendRequestId(requestId),
    requester = UserProfile(
        id = UserId(userId),
        username = username,
        displayName = displayName,
        avatarUrl = avatarUrl,
    ),
    sentAt = sentAt,
)

/** `send_friend_request` only returns `pending` or `accepted`. */
internal fun FriendshipStatusDto.toRequestOutcome(): FriendRequestOutcome = when (this) {
    FriendshipStatusDto.Accepted -> FriendRequestOutcome.BecameFriends
    FriendshipStatusDto.Pending, FriendshipStatusDto.Declined -> FriendRequestOutcome.RequestSent
}
