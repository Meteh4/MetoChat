package com.metoly.metochat.core.domain.friend.repository

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.friend.FriendRequest
import com.metoly.metochat.core.model.friend.FriendRequestId
import com.metoly.metochat.core.model.friend.FriendRequestOutcome
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import kotlinx.coroutines.flow.Flow

/** Friend requests and friendships of the signed-in user. */
public interface FriendRepository {

    /** Pending requests addressed to the signed-in user; live-updated while collected. */
    public fun observeIncomingRequests(): Flow<AppResult<List<FriendRequest>, FriendError>>

    /** Accepted friends of the signed-in user; live-updated while collected. */
    public fun observeFriends(): Flow<AppResult<List<UserProfile>, FriendError>>

    public suspend fun sendFriendRequest(userId: UserId): AppResult<FriendRequestOutcome, FriendError>

    public suspend fun respondToFriendRequest(requestId: FriendRequestId, accept: Boolean): EmptyResult<FriendError>
}
