package com.metoly.metochat.core.data.user

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.common.signedInUserId
import com.metoly.metochat.core.data.friend.toFriendError
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.user.repository.UserRepository
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.network.user.UserRemoteDataSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow

internal class SupabaseUserRepository(
    private val remote: UserRemoteDataSource,
    private val sessionRepository: SessionRepository,
) : UserRepository {

    private val log = Logger.withTag("UserRepository")

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeCurrentUserProfile(): Flow<UserProfile?> =
        sessionRepository.signedInUserId().flatMapLatest { userId ->
            flow {
                if (userId == null) {
                    emit(null)
                } else {
                    val profile = suspendRunCatching { remote.fetchProfile(userId) }
                        .onFailure { log.w(it) { "Loading the current profile failed" } }
                        .getOrNull()
                    emit(profile?.toDomain())
                }
            }
        }

    override suspend fun findByUsername(username: String): AppResult<UserProfile?, FriendError> =
        suspendRunCatching { remote.findByUsername(username) }.fold(
            onSuccess = { AppResult.Success(it?.toDomain()) },
            onFailure = { error ->
                log.w(error) { "User search failed" }
                AppResult.Failure(error.toFriendError())
            },
        )
}
