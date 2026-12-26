@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.user

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.common.retryDelay
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.friend.toFriendError
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.database.dao.ProfileDao
import com.metoly.metochat.core.domain.user.repository.UserRepository
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.network.user.UserRemoteDataSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Public profiles. The signed-in user's own profile is stored on the device (offline start shows
 * it) and refreshed once per session while online; searches always ask the server.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class OfflineFirstUserRepository(
    private val remote: UserRemoteDataSource,
    private val profiles: ProfileDao,
    private val owner: LocalDataOwner,
    private val network: NetworkMonitor,
) : UserRepository {

    private val log = Logger.withTag("UserRepository")

    override fun observeCurrentUserProfile(): Flow<UserProfile?> =
        owner.userId.flatMapLatest { userId ->
            if (userId == null) {
                flowOf<UserProfile?>(null)
            } else {
                channelFlow {
                    launch {
                        network.isOnline.collectLatest { online -> if (online) refreshProfile(userId) }
                    }
                    profiles.observe(userId).map { it?.toDomain() }.collect { send(it) }
                }
            }
        }.distinctUntilChanged()

    /** Fetches the profile until it succeeds (or the server says it does not exist). */
    private suspend fun refreshProfile(userId: String) {
        var attempt = 0
        while (true) {
            val error = suspendRunCatching {
                remote.fetchProfile(userId)?.let { profiles.upsert(it.toEntity()) }
            }.exceptionOrNull() ?: return
            log.w(error) { "Loading the current profile failed" }
            if (error.toFriendError() == FriendError.SessionExpired) return
            delay(retryDelay(attempt++))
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

    override suspend fun getProfile(userId: UserId): AppResult<UserProfile?, FriendError> =
        suspendRunCatching { remote.fetchProfile(userId.value) }.fold(
            onSuccess = { AppResult.Success(it?.toDomain()) },
            onFailure = { error ->
                log.w(error) { "Loading a profile failed" }
                AppResult.Failure(error.toFriendError())
            },
        )
}
