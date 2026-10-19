@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.friend.repository

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.friend.FriendCursor
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.friend.FriendRequest
import com.metoly.metochat.core.model.friend.FriendRequestId
import com.metoly.metochat.core.model.friend.FriendRequestOutcome
import com.metoly.metochat.core.model.friend.ReportReason
import com.metoly.metochat.core.model.friend.UserRelationship
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.paging.SearchPage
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

    /**
     * One page of friends whose username or display name matches [query], in the same name order as
     * [observeFriends]; the first page, or the one after [after].
     *
     * This asks the server, because the device only stores the pages it has shown: filtering what is
     * stored would silently miss friends that were never loaded (R-PAGE-2, R-PAGE-8). A blank
     * [query] returns nothing — the list itself is what to show then.
     */
    public suspend fun searchFriends(
        query: String,
        after: FriendCursor?,
    ): AppResult<SearchPage<UserProfile, FriendCursor>, FriendError>

    public suspend fun sendFriendRequest(userId: UserId): AppResult<FriendRequestOutcome, FriendError>

    /** Answers a request; it leaves [observeIncomingRequests] at once on success. */
    public suspend fun respondToFriendRequest(requestId: FriendRequestId, accept: Boolean): EmptyResult<FriendError>

    /**
     * Where the signed-in user stands with [userId] (ADR 0029): read from the server and read
     * again whenever a friendship or a block of the signed-in user changes.
     */
    public fun observeRelationship(userId: UserId): Flow<AppResult<UserRelationship, FriendError>>

    /** Ends the friendship with [userId]; both may ask again later. */
    public suspend fun removeFriend(userId: UserId): EmptyResult<FriendError>

    /** Blocks [userId]: no message, request or direct chat passes between the two until [unblockUser]. */
    public suspend fun blockUser(userId: UserId): EmptyResult<FriendError>

    public suspend fun unblockUser(userId: UserId): EmptyResult<FriendError>

    /** Reports [userId] for [reason]; [conversationId] is the chat the report is made from, if any. */
    public suspend fun reportUser(
        userId: UserId,
        reason: ReportReason,
        details: String?,
        conversationId: ConversationId?,
    ): EmptyResult<FriendError>
}
