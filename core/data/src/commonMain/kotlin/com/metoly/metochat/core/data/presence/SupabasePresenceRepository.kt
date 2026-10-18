@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.presence

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.data.common.signedInUserId
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.presence.repository.PresenceRepository
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.presence.PresenceRemoteDataSource
import kotlin.math.min
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.shareIn
import kotlin.collections.emptySet

/**
 * One Presence connection for the whole app, shared by every screen that shows online status.
 * It stays joined while anything collects it and leaves 5 s after the last collector stops
 * (e.g. the app was sent to the background). Offline it shows no one and does not try to connect
 * (PROJECT_RULES §8.8); it joins again when the connection returns.
 */
internal class SupabasePresenceRepository(
    remote: PresenceRemoteDataSource,
    sessionRepository: SessionRepository,
    network: NetworkMonitor,
    applicationScope: CoroutineScope,
) : PresenceRepository {

    private val log = Logger.withTag("PresenceRepository")

    @OptIn(ExperimentalCoroutinesApi::class)
    private val onlineUserIds: SharedFlow<Set<UserId>> = combine(sessionRepository.signedInUserId(), network.isOnline) { userId, online ->
        userId.takeIf { online }
    }
        .distinctUntilChanged()
        .flatMapLatest { userId ->
            if (userId == null) flowOf(NoOneOnline) else onlineUserIdsOf(remote, userId)
        }
        .shareIn(applicationScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), replay = 1)

    override fun observeOnlineUserIds(): Flow<Set<UserId>> = onlineUserIds

    /** Online users while signed in as [userId]; reconnects with exponential backoff, showing no one meanwhile. */
    private fun onlineUserIdsOf(remote: PresenceRemoteDataSource, userId: String): Flow<Set<UserId>> =
        remote.onlineUserIds(userId)
            .map<Set<String>, Set<UserId>> { ids -> ids.mapTo(HashSet(ids.size), ::UserId) }
            .retryWhen { cause, attempt ->
                log.w(cause) { "Presence connection failed (attempt ${attempt + 1}), retrying" }
                emit(NoOneOnline)
                delay(min(MAX_RETRY_DELAY_SECONDS, 1L shl attempt.toInt().coerceAtMost(MAX_SHIFT)).seconds)
                true
            }
            .onStart { emit(NoOneOnline) }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val MAX_RETRY_DELAY_SECONDS = 30L
        const val MAX_SHIFT = 5
        val NoOneOnline: Set<UserId> = emptySet()
    }
}
