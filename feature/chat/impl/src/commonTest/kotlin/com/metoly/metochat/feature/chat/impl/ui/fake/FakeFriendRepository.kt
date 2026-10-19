@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.fake

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.friend.repository.FriendRepository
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf

/** The chat only reads the relationship with its peer and lifts a block (ADR 0029). */
@Suppress("unused")
class FakeFriendRepository : FriendRepository {
    val relationship = MutableStateFlow<AppResult<UserRelationship, FriendError>>(
        AppResult.Success(UserRelationship.None),
    )
    val unblockedUsers = mutableListOf<UserId>()

    override fun observeIncomingRequests(): Flow<AppResult<PagedList<FriendRequest>, FriendError>> =
        flowOf(AppResult.Success(PagedList(isLoaded = true)))

    override suspend fun loadMoreIncomingRequests(): EmptyResult<FriendError> = AppResult.Success(Unit)

    override fun observeFriends(): Flow<AppResult<PagedList<UserProfile>, FriendError>> =
        flowOf(AppResult.Success(PagedList(isLoaded = true)))

    override suspend fun loadMoreFriends(): EmptyResult<FriendError> = AppResult.Success(Unit)

    override suspend fun searchFriends(
        query: String,
        after: FriendCursor?,
    ): AppResult<SearchPage<UserProfile, FriendCursor>, FriendError> =
        AppResult.Success(SearchPage(items = emptyList()))

    override suspend fun sendFriendRequest(userId: UserId): AppResult<FriendRequestOutcome, FriendError> =
        AppResult.Success(FriendRequestOutcome.RequestSent)

    override suspend fun respondToFriendRequest(requestId: FriendRequestId, accept: Boolean): EmptyResult<FriendError> =
        AppResult.Success(Unit)

    override fun observeRelationship(userId: UserId): Flow<AppResult<UserRelationship, FriendError>> = relationship

    override suspend fun removeFriend(userId: UserId): EmptyResult<FriendError> = AppResult.Success(Unit)

    override suspend fun blockUser(userId: UserId): EmptyResult<FriendError> = AppResult.Success(Unit)

    override suspend fun unblockUser(userId: UserId): EmptyResult<FriendError> {
        unblockedUsers += userId
        relationship.value = AppResult.Success(UserRelationship.None)
        return AppResult.Success(Unit)
    }

    override suspend fun reportUser(
        userId: UserId,
        reason: ReportReason,
        details: String?,
        conversationId: ConversationId?,
    ): EmptyResult<FriendError> = AppResult.Success(Unit)
}
