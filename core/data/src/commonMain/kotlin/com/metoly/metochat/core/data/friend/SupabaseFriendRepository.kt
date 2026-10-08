package com.metoly.metochat.core.data.friend

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.common.liveQuery
import com.metoly.metochat.core.data.common.signedInUserId
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.friend.repository.FriendRepository
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.friend.FriendRequest
import com.metoly.metochat.core.model.friend.FriendRequestId
import com.metoly.metochat.core.model.friend.FriendRequestOutcome
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.network.friend.FriendRemoteDataSource
import kotlinx.coroutines.flow.Flow

internal class SupabaseFriendRepository(
    private val remote: FriendRemoteDataSource,
    private val sessionRepository: SessionRepository,
) : FriendRepository {

    private val log = Logger.withTag("FriendRepository")

    override fun observeIncomingRequests(): Flow<AppResult<List<FriendRequest>, FriendError>> = liveQuery(
        signedInUserId = sessionRepository.signedInUserId(),
        changes = remote::friendshipChanges,
        mapError = Throwable::toFriendError,
    ) {
        remote.fetchIncomingRequests().map { it.toDomain() }
    }

    override fun observeFriends(): Flow<AppResult<List<UserProfile>, FriendError>> = liveQuery(
        signedInUserId = sessionRepository.signedInUserId(),
        changes = remote::friendshipChanges,
        mapError = Throwable::toFriendError,
    ) {
        remote.fetchFriends().map { it.toDomain() }
    }

    override suspend fun sendFriendRequest(userId: UserId): AppResult<FriendRequestOutcome, FriendError> =
        suspendRunCatching { remote.sendFriendRequest(userId.value) }.fold(
            onSuccess = { AppResult.Success(it.toRequestOutcome()) },
            onFailure = { error ->
                log.w(error) { "Sending a friend request failed" }
                AppResult.Failure(error.toFriendError())
            },
        )

    override suspend fun respondToFriendRequest(
        requestId: FriendRequestId,
        accept: Boolean,
    ): EmptyResult<FriendError> =
        suspendRunCatching { remote.respondToFriendRequest(requestId.value, accept) }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { error ->
                log.w(error) { "Responding to a friend request failed" }
                AppResult.Failure(error.toFriendError())
            },
        )
}
