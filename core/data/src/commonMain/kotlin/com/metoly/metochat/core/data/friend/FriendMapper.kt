@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.friend

import com.metoly.metochat.core.model.friend.FriendRequestId
import com.metoly.metochat.core.model.friend.FriendRequestOutcome
import com.metoly.metochat.core.model.friend.FriendshipState
import com.metoly.metochat.core.model.friend.UserRelationship
import com.metoly.metochat.core.network.friend.dto.FriendshipStatusDto
import com.metoly.metochat.core.network.friend.dto.UserRelationshipDto

/** `send_friend_request` only returns `pending` or `accepted`. */
internal fun FriendshipStatusDto.toRequestOutcome(): FriendRequestOutcome = when (this) {
    FriendshipStatusDto.Accepted -> FriendRequestOutcome.BecameFriends
    FriendshipStatusDto.Pending, FriendshipStatusDto.Declined -> FriendRequestOutcome.RequestSent
}

/** `get_user_relationship`: the pending request's side tells who asked. */
internal fun UserRelationshipDto.toDomain(): UserRelationship = UserRelationship(
    friendship = when (friendshipStatus) {
        FriendshipStatusDto.Accepted -> FriendshipState.Friends
        FriendshipStatusDto.Pending -> when {
            requestedByMe == true -> FriendshipState.RequestSent
            requestId != null -> requestId?.let {
                FriendshipState.RequestReceived(FriendRequestId(it))
            } ?: FriendshipState.None
            else -> FriendshipState.None
        }
        FriendshipStatusDto.Declined, null -> FriendshipState.None
    },
    isBlockedByMe = blockedByMe,
)
