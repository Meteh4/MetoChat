package com.metoly.metochat.core.data.friend

import com.metoly.metochat.core.model.friend.FriendRequestOutcome
import com.metoly.metochat.core.network.friend.dto.FriendshipStatusDto

/** `send_friend_request` only returns `pending` or `accepted`. */
internal fun FriendshipStatusDto.toRequestOutcome(): FriendRequestOutcome = when (this) {
    FriendshipStatusDto.Accepted -> FriendRequestOutcome.BecameFriends
    FriendshipStatusDto.Pending, FriendshipStatusDto.Declined -> FriendRequestOutcome.RequestSent
}
