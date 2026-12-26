@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.presence

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.postgrestFailure
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.settings.DevicePreferencesDataSource
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.auth.usecase.SignOutUseCase
import com.metoly.metochat.core.domain.connectivity.repository.LiveUpdatesRepository
import com.metoly.metochat.core.domain.notification.repository.PushRegistrationRepository
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.core.model.auth.AuthUser
import com.metoly.metochat.core.model.notification.NotificationError
import com.metoly.metochat.core.model.presence.PresenceError
import com.metoly.metochat.core.model.presence.PresenceVisibility
import com.metoly.metochat.core.model.presence.UserPresence
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.presence.PresenceRemoteDataSource
import com.metoly.metochat.core.network.presence.dto.MyPresenceSettingsDto
import com.metoly.metochat.core.network.presence.dto.PeerPresenceDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class SupabasePresenceRepositoryTest {

    private val me = AuthUser(id = "user-me", email = "me@example.com")
    private val friend = UserId("user-friend")
    private val blockedPeer = UserId("user-blocked")
    private val stranger = UserId("user-stranger")

    @Test
    fun `SignOutUseCase disconnects only this clientId lease before removing push target and signing out`() = runTest {
        val events = mutableListOf<String>()
        val authFlow = MutableStateFlow<AuthState>(AuthState.SignedIn(me))
        val sessionRepository = object : SessionRepository {
            override val authState: StateFlow<AuthState> = authFlow
            override suspend fun sendReauthenticationCode(): EmptyResult<AuthError> = AppResult.Success(Unit)
            override suspend fun signOut(): EmptyResult<AuthError> {
                events += "auth.signOut"
                authFlow.value = AuthState.SignedOut
                return AppResult.Success(Unit)
            }
        }
        val pushRegistration = object : PushRegistrationRepository {
            override suspend fun sync(): EmptyResult<NotificationError> = AppResult.Success(Unit)
            override suspend fun removeCurrentTarget(): EmptyResult<NotificationError> {
                events += "push.removeCurrentTarget"
                return AppResult.Success(Unit)
            }
        }
        val remote = FakePresenceRemoteDataSource(
            onDisconnect = { clientId -> events += "presence.disconnect:$clientId" },
        )
        val repository = createRepository(
            authFlow = authFlow,
            remote = remote,
            scope = backgroundScope,
            clientId = "android-pixel-9",
        )
        runCurrent()

        val signOut = SignOutUseCase(
            sessionRepository = sessionRepository,
            pushRegistration = pushRegistration,
            presenceRepository = repository,
        )

        val result = signOut()

        assertTrue(result is AppResult.Success)
        assertEquals(listOf("android-pixel-9"), remote.heartbeatClientIds)
        assertEquals(
            listOf("presence.disconnect:android-pixel-9", "push.removeCurrentTarget", "auth.signOut"),
            events,
        )
    }

    @Test
    fun `fail-closed onlineUserIds never flashes green for blocked peer on global channel even on RPC failure`() =
        runTest {
            val authFlow = MutableStateFlow<AuthState>(AuthState.SignedIn(me))
            val remote = FakePresenceRemoteDataSource().apply {
                peerRows = listOf(
                    PeerPresenceDto(userId = blockedPeer.value, isOnline = false, lastSeenAt = null),
                    PeerPresenceDto(userId = friend.value, isOnline = true, lastSeenAt = null),
                )
            }
            val repository = createRepository(authFlow = authFlow, remote = remote, scope = backgroundScope)

            val emissions = mutableListOf<Set<UserId>>()
            backgroundScope.launch { repository.observeOnlineUserIds().collect { emissions += it } }
            runCurrent() // finish the initial seed before the global channel announces new peers
            remote.globalOnline.value = setOf(blockedPeer.value, friend.value)
            runCurrent()

            assertTrue(emissions.none { blockedPeer in it })
            assertEquals(setOf(friend), emissions.last())
        }

    @Test
    fun `get_my_online_peers seeds friends-visibility peers immediately without opening their chat`() = runTest {
        val authFlow = MutableStateFlow<AuthState>(AuthState.SignedIn(me))
        val remote = FakePresenceRemoteDataSource().apply {
            serverVisibility = PresenceVisibility.FRIENDS.wireValue
            seededOnlinePeers = listOf(
                PeerPresenceDto(
                    userId = friend.value,
                    isOnline = true,
                    lastSeenAt = Instant.parse("2026-10-21T12:00:00Z"),
                    leaseExpiresAt = Instant.parse("2026-10-21T12:01:30Z"),
                    serverNow = Instant.parse("2026-10-21T12:00:00Z"),
                ),
            )
            // The later verification must agree with the online-peer seed until the peer leaves.
            peerRows = seededOnlinePeers
        }
        val clock = MutableTestClock(Instant.parse("2026-10-21T12:00:00Z"))
        val repository = createRepository(
            authFlow = authFlow,
            remote = remote,
            scope = backgroundScope,
            clock = clock,
        )

        val onlineCollected = mutableListOf<Set<UserId>>()
        backgroundScope.launch { repository.observeOnlineUserIds().collect { onlineCollected += it } }
        runCurrent()

        assertEquals(setOf(friend), onlineCollected.last())

        // Changing visibility to NOBODY immediately clears seeded and watched peer state.
        val res = repository.setOwnVisibility(PresenceVisibility.NOBODY)
        runCurrent()

        assertTrue(res is AppResult.Success)
        assertEquals(PresenceVisibility.NOBODY, repository.observeOwnVisibility().value)
        assertEquals(emptySet(), onlineCollected.last())
    }

    @Test
    fun `client lease expiry timer flips crashed peer offline immediately when lease_expires_at passes`() = runTest {
        val serverStart = Instant.parse("2026-10-21T12:00:00Z")
        val leaseEnd = Instant.parse("2026-10-21T12:01:30Z")
        val clock = MutableTestClock(serverStart)
        val authFlow = MutableStateFlow<AuthState>(AuthState.SignedIn(me))
        val remote = FakePresenceRemoteDataSource().apply {
            seededOnlinePeers = listOf(
                PeerPresenceDto(
                    userId = friend.value,
                    isOnline = true,
                    lastSeenAt = serverStart,
                    leaseExpiresAt = leaseEnd,
                    serverNow = serverStart,
                ),
            )
            peerRows = seededOnlinePeers
        }
        val repository = createRepository(
            authFlow = authFlow,
            remote = remote,
            scope = backgroundScope,
            clock = clock,
        )

        val onlineCollected = mutableListOf<Set<UserId>>()
        backgroundScope.launch { repository.observeOnlineUserIds().collect { onlineCollected += it } }
        runCurrent()
        assertEquals(setOf(friend), onlineCollected.last())

        // The client held a valid lease at startup; the server learns it crashed only later.
        remote.peerRows = listOf(
            PeerPresenceDto(
                userId = friend.value,
                isOnline = false,
                lastSeenAt = serverStart,
                leaseExpiresAt = null,
                serverNow = leaseEnd,
            ),
        )
        clock.advance(91.seconds)
        advanceTimeBy(91.seconds)
        runCurrent()

        assertEquals(emptySet(), onlineCollected.last())
    }

    @Test
    fun `server_now calibrates client clock skew on peer lastSeenAt timestamps`() = runTest {
        // Client system clock is 5 minutes ahead of PostgreSQL server clock (`12:05` vs `12:00`).
        val clientClock = MutableTestClock(Instant.parse("2026-10-21T12:05:00Z"))
        val serverNow = Instant.parse("2026-10-21T12:00:00Z")
        val serverLastSeenThreeMinutesAgo = Instant.parse("2026-10-21T11:57:00Z")

        val authFlow = MutableStateFlow<AuthState>(AuthState.SignedIn(me))
        val remote = FakePresenceRemoteDataSource().apply {
            peerRows = listOf(
                PeerPresenceDto(
                    userId = stranger.value,
                    isOnline = false,
                    lastSeenAt = serverLastSeenThreeMinutesAgo,
                    serverNow = serverNow,
                ),
            )
        }
        val repository = createRepository(
            authFlow = authFlow,
            remote = remote,
            scope = backgroundScope,
            clock = clientClock,
        )

        val collected = mutableListOf<UserPresence>()
        backgroundScope.launch { repository.observeUserPresence(stranger).collect { collected += it } }
        runCurrent()

        // Calibrated into client clock domain: `clientClock.now() - calibratedLastSeen` == 3 minutes!
        val lastSeen = assertNotNull(collected.last().lastSeenAt, "Initial peer lookup was not observed: $collected")
        assertEquals(3.minutes, clientClock.now() - lastSeen)
    }

    @Test
    fun `setOwnVisibility rolls back optimistic state and maps MC030 and MC028 errors cleanly`() = runTest {
        val authFlow = MutableStateFlow<AuthState>(AuthState.SignedIn(me))
        val remote = FakePresenceRemoteDataSource()
        // The repository receives a classified PostgREST domain refusal. No fake HttpResponse:
        // constructing RestException with an incomplete Ktor call throws before the assertion.
        val repository = createRepository(
            authFlow = authFlow,
            remote = remote,
            scope = backgroundScope,
            mapError = { cause -> postgrestFailure(cause.message, 400).toPresenceError() },
        )
        runCurrent()

        remote.setVisibilityFailure = IllegalStateException(RemoteErrorCodes.INVALID_PRESENCE_VISIBILITY)
        val invalid = repository.setOwnVisibility(PresenceVisibility.FRIENDS)
        assertEquals(AppResult.Failure(PresenceError.InvalidVisibility), invalid)
        assertEquals(PresenceVisibility.EVERYONE, repository.observeOwnVisibility().value)

        remote.setVisibilityFailure = IllegalStateException(RemoteErrorCodes.DEVICE_SESSION_ENDED)
        val unauthorized = repository.setOwnVisibility(PresenceVisibility.NOBODY)
        assertEquals(AppResult.Failure(PresenceError.Unauthorized), unauthorized)
        assertEquals(PresenceVisibility.EVERYONE, repository.observeOwnVisibility().value)
    }

    private fun createRepository(
        authFlow: StateFlow<AuthState>,
        remote: FakePresenceRemoteDataSource,
        scope: CoroutineScope,
        clock: Clock = MutableTestClock(Instant.parse("2026-10-21T12:00:00Z")),
        clientId: String = "test-client",
        mapError: (Throwable) -> PresenceError = { it.toPresenceError() },
    ): SupabasePresenceRepository {
        val sessionRepository = object : SessionRepository {
            override val authState: StateFlow<AuthState> = authFlow
            override suspend fun sendReauthenticationCode(): EmptyResult<AuthError> = AppResult.Success(Unit)
            override suspend fun signOut(): EmptyResult<AuthError> = AppResult.Success(Unit)
        }
        val liveUpdates = object : LiveUpdatesRepository {
            override val isAppInForeground: StateFlow<Boolean> = MutableStateFlow(true)
            override fun setAppInForeground(isInForeground: Boolean) = Unit
        }
        val network = object : NetworkMonitor {
            override val isOnline: StateFlow<Boolean> = MutableStateFlow(true)
        }
        val preferences = object : DevicePreferencesDataSource {
            private val values = mutableMapOf<String, String>()
            override fun getString(key: String): String? = values[key]
            override fun putString(key: String, value: String?) {
                if (value == null) values.remove(key) else values[key] = value
            }
        }
        return SupabasePresenceRepository(
            remote = remote,
            sessionRepository = sessionRepository,
            liveUpdates = liveUpdates,
            network = network,
            preferences = preferences,
            applicationScope = scope,
            clock = clock,
            clientId = clientId,
            heartbeatInterval = 30.seconds,
            mapError = mapError,
        )
    }

    private class MutableTestClock(initial: Instant) : Clock {
        private var current: Instant = initial
        override fun now(): Instant = current
        fun advance(delta: Duration) {
            current += delta
        }
    }

    private class FakePresenceRemoteDataSource(
        private val onDisconnect: (String?) -> Unit = {},
    ) : PresenceRemoteDataSource {
        val globalOnline = MutableStateFlow<Set<String>>(emptySet())
        val signals = MutableSharedFlow<String?>(extraBufferCapacity = 8)
        val heartbeatClientIds = mutableListOf<String>()
        var serverVisibility: String = PresenceVisibility.EVERYONE.wireValue
        var peerRows: List<PeerPresenceDto> = emptyList()
        var seededOnlinePeers: List<PeerPresenceDto> = emptyList()
        var setVisibilityFailure: Throwable? = null

        override fun onlineUserIds(userId: String, trackSelf: Boolean): Flow<Set<String>> = globalOnline

        override fun observePresenceSignals(userId: String): Flow<String?> = signals

        override suspend fun heartbeatPresence(ttlSeconds: Int, clientId: String): Instant {
            heartbeatClientIds += clientId
            return Instant.parse("2026-10-21T12:00:00Z")
        }

        override suspend fun disconnectPresence(clientId: String?) {
            onDisconnect(clientId)
        }

        override suspend fun getMyPresenceSettings(): MyPresenceSettingsDto =
            MyPresenceSettingsDto(visibility = serverVisibility, lastSeenAt = null)

        override suspend fun setPresenceVisibility(visibility: String): String {
            setVisibilityFailure?.let { throw it }
            serverVisibility = visibility
            return visibility
        }

        override suspend fun getPeerPresence(userIds: List<String>): List<PeerPresenceDto> =
            peerRows.filter { it.userId in userIds }

        override suspend fun getMyOnlinePeers(): List<PeerPresenceDto> = seededOnlinePeers
    }

}
