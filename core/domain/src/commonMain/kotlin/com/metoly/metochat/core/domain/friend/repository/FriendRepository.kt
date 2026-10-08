package com.metoly.metochat.core.domain.friend.repository

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.friend.FriendRequest
import com.metoly.metochat.core.model.friend.FriendRequestId
import com.metoly.metochat.core.model.friend.FriendRequestOutcome
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import kotlinx.coroutines.flow.Flow

/**
 * Friend requests and friendships of the signed-in user. Both lists are stored on the device and
 * read page by page, like [com.metoly.metochat.core.domain.conversation.repository.ConversationRepository].
 */
public interface FriendRepository {

    /** Pending requests addressed to the signed-in user, newest first; live-updated while collected. */
    public fun observeIncomingRequests(): Flow<AppResult<PagedList<FriendRequest>, FriendError>>

    /** Adds the next page to [observeIncomingRequests]. */
    public suspend fun loadMoreIncomingRequests(): EmptyResult<FriendError>

    /** Accepted friends of the signed-in user by name; live-updated while collected. */
    public fun observeFriends(): Flow<AppResult<PagedList<UserProfile>, FriendError>>

    /** Adds the next page to [observeFriends]. */
    public suspend fun loadMoreFriends(): EmptyResult<FriendError>

    public suspend fun sendFriendRequest(userId: UserId): AppResult<FriendRequestOutcome, FriendError>

    /** Answers a request; it leaves [observeIncomingRequests] at once on success. */
    public suspend fun respondToFriendRequest(requestId: FriendRequestId, accept: Boolean): EmptyResult<FriendError>
}
