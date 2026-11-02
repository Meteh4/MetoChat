@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.user

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.e2ee.MlsDeviceOnboarding
import com.metoly.metochat.core.data.e2ee.MlsEnrollmentOutcome
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.connectivity.repository.LiveUpdatesRepository
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.model.user.DeviceSessionError
import com.metoly.metochat.core.model.user.LocalDeviceInfo
import com.metoly.metochat.core.network.user.DeviceSessionRemoteDataSource
import com.metoly.metochat.core.network.user.dto.DeviceSessionDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield

@OptIn(ExperimentalCoroutinesApi::class)
class DeviceSessionRepositoryTest {

    @Test
    fun `maps MC028 to SessionEnded and MC029 to NotFound`() {
        assertEquals(
            DeviceSessionError.SessionEnded,
            RemoteFailure.Domain(RemoteErrorCodes.DEVICE_SESSION_ENDED).toDeviceSessionError(),
        )
        assertEquals(
            DeviceSessionError.NotFound,
            RemoteFailure.Domain(RemoteErrorCodes.DEVICE_SESSION_NOT_FOUND).toDeviceSessionError(),
        )
        assertEquals(
            DeviceSessionError.SessionExpired,
            RemoteFailure.SessionExpired.toDeviceSessionError(),
        )
        assertEquals(
            DeviceSessionError.Network,
            RemoteFailure.Network.toDeviceSessionError(),
        )
    }

    @Test
    fun `signed in owner registers this device and lists the sessions`() = runTest {
        val remote = FakeDeviceSessionRemote().apply { listResult = listOf(currentDto, otherDto) }
        val repository = repository(remote = remote)

        runCurrent()

        assertEquals(1, remote.registerCalls)
        assertEquals("current", repository.sessions.value?.first()?.id)
        assertTrue(repository.sessions.value?.first()?.isCurrent == true)
        assertEquals(2, repository.sessions.value?.size)
    }

    @Test
    fun `MLS onboarding starts only after authenticated registration and refresh`() = runTest {
        val remote = FakeDeviceSessionRemote().apply { listResult = listOf(currentDto) }
        val onboarding = FakeMlsOnboarding()
        repository(remote = remote, mlsOnboarding = onboarding)
        runCurrent()
        assertEquals(listOf("user-1" to "installation-1"), onboarding.calls)

        val noCurrent = FakeMlsOnboarding()
        repository(remote = FakeDeviceSessionRemote().apply {
            listResult = listOf(otherDto)
        }, mlsOnboarding = noCurrent)
        runCurrent()
        assertTrue(noCurrent.calls.isEmpty())

        val refreshFailed = FakeMlsOnboarding()
        repository(remote = FakeDeviceSessionRemote().apply {
            listFailure = IllegalStateException("offline")
        }, mlsOnboarding = refreshFailed)
        runCurrent()
        assertTrue(refreshFailed.calls.isEmpty())

        val registrationFailed = FakeMlsOnboarding()
        repository(remote = FakeDeviceSessionRemote().apply {
            registerFailure = IllegalStateException("offline")
        }, mlsOnboarding = registrationFailed)
        runCurrent()
        assertTrue(registrationFailed.calls.isEmpty())
    }

    @Test
    fun `explicit MLS chat setup registers and refreshes the same installation first`() = runTest {
        val remote = FakeDeviceSessionRemote().apply { listResult = listOf(currentDto) }
        val onboarding = FakeMlsOnboarding()
        val repository = repository(remote = remote, mlsOnboarding = onboarding)

        assertEquals(MlsEnrollmentOutcome.SessionChanged,
            repository.ensureForChat("user-1", "a-different-installation"))
        assertEquals(0, remote.registerCalls)
        assertTrue(onboarding.calls.isEmpty())

        // Do not run the launch-time job: an immediate user tap must complete the same
        // authenticated registration and session refresh before provisioning any signer.
        assertEquals(MlsEnrollmentOutcome.Available(1),
            repository.ensureForChat("user-1", "installation-1"))
        assertEquals(1, remote.registerCalls)
        assertEquals(listOf("user-1" to "installation-1"), onboarding.calls)
        assertTrue(repository.sessions.value?.any { it.isCurrent } == true)
    }

    @Test
    fun `explicit MLS setup cannot provision after a failed registration or current-session check`() = runTest {
        val remote = FakeDeviceSessionRemote().apply { listResult = listOf(otherDto) }
        val onboarding = FakeMlsOnboarding()
        val repository = repository(remote = remote, mlsOnboarding = onboarding)

        assertEquals(MlsEnrollmentOutcome.RemoteUnavailable,
            repository.ensureForChat("user-1", "installation-1"))
        assertTrue(onboarding.calls.isEmpty())

        remote.listResult = listOf(currentDto)
        remote.registerFailure = IllegalStateException("offline")
        assertEquals(MlsEnrollmentOutcome.RemoteUnavailable,
            repository.ensureForChat("user-1", "installation-1"))
        assertTrue(onboarding.calls.isEmpty())
    }

    @Test
    fun `realtime signal refreshes the list`() = runTest {
        val remote = FakeDeviceSessionRemote().apply { listResult = listOf(currentDto) }
        val repository = repository(remote = remote)
        runCurrent()
        assertEquals(1, repository.sessions.value?.size)

        remote.listResult = listOf(currentDto, otherDto)
        remote.signals.emit(Unit)
        runCurrent()

        assertEquals(2, repository.sessions.value?.size)
    }

    @Test
    fun `revoking a device removes its row`() = runTest {
        val remote = FakeDeviceSessionRemote().apply { listResult = listOf(currentDto, otherDto) }
        val repository = repository(remote = remote)
        runCurrent()

        val result = repository.revoke("other")

        assertEquals(listOf("other"), remote.revokedIds)
        assertTrue(result is AppResult.Success)
        assertEquals(listOf("current"), repository.sessions.value?.map { it.id })
    }

    @Test
    fun `revoking every other device keeps only this one`() = runTest {
        val remote = FakeDeviceSessionRemote().apply {
            listResult = listOf(currentDto, otherDto)
            revokeOthersResult = 1
        }
        val repository = repository(remote = remote)
        runCurrent()

        val result = repository.revokeOthers()

        assertEquals(1, remote.revokeOthersCalls)
        assertEquals(1, (result as AppResult.Success).data)
        assertEquals(listOf("current"), repository.sessions.value?.map { it.id })
    }

    @Test
    fun `signing out clears the list`() = runTest {
        val owner = FakeOwner("user-1")
        val remote = FakeDeviceSessionRemote().apply { listResult = listOf(currentDto) }
        val repository = repository(remote = remote, owner = owner)
        runCurrent()
        assertEquals(1, repository.sessions.value?.size)

        owner.userId.value = null
        runCurrent()

        assertNull(repository.sessions.value)
    }

    @Test
    fun `heartbeat is throttled while the app stays in the foreground`() = runTest {
        val remote = FakeDeviceSessionRemote().apply { listResult = listOf(currentDto) }
        val clock = FakeClock(Instant.parse("2026-10-21T10:00:00Z"))
        val liveUpdates = FakeLiveUpdates()
        repository(remote = remote, clock = clock, liveUpdates = liveUpdates)
        runCurrent()

        // Registration just reported in, so an immediate foreground entry stays quiet.
        liveUpdates.enterForeground()
        runCurrent()
        assertEquals(0, remote.touchCalls)

        clock.current += 6.minutes
        liveUpdates.enterForeground()
        runCurrent()
        assertEquals(1, remote.touchCalls)

        clock.current += 2.minutes
        liveUpdates.enterForeground()
        runCurrent()
        assertEquals(1, remote.touchCalls)

        clock.current += 10.minutes
        liveUpdates.enterForeground()
        runCurrent()
        assertEquals(2, remote.touchCalls)
    }

    /**
     * The ticker is off unless a test asks for it. All repository jobs live in backgroundScope,
     * which advanceUntilIdle deliberately skips; runCurrent drives their immediate work without
     * accidentally advancing a periodic ticker.
     */
    @Test
    fun `a list that reports the session ended signs this device out`() = runTest {
        val remote = FakeDeviceSessionRemote()
        val sessionRepository = FakeSessionRepository()
        val repository = repository(
            remote = remote,
            sessionRepository = sessionRepository,
            mapError = { DeviceSessionError.SessionEnded },
        )
        runCurrent()

        // Registration and the launch-time refresh succeeded; the server now says the session died.
        remote.listFailure = IllegalStateException("MC028")
        val result = repository.refresh()

        assertEquals(DeviceSessionError.SessionEnded, (result as AppResult.Failure).error)
        assertEquals(1, sessionRepository.signOutCalls)
        assertNull(repository.sessions.value)
    }

    @Test
    fun `a network failure never signs this device out`() = runTest {
        val remote = FakeDeviceSessionRemote()
        val sessionRepository = FakeSessionRepository()
        val repository = repository(
            remote = remote,
            sessionRepository = sessionRepository,
            mapError = { DeviceSessionError.Network },
        )
        runCurrent()

        remote.listFailure = IllegalStateException("offline")
        repository.refresh()

        assertEquals(0, sessionRepository.signOutCalls)
    }

    @Test
    fun `a device left in the foreground keeps checking in`() = runTest {
        val remote = FakeDeviceSessionRemote().apply { listResult = listOf(currentDto) }
        val liveUpdates = FakeLiveUpdates()
        repository(remote = remote, liveUpdates = liveUpdates, heartbeatInterval = 15.minutes)
        runCurrent()

        // No `advanceUntilIdle` past this point: the ticker is an endless delay chain.
        liveUpdates.enterForeground()
        runCurrent()
        // Registration reported a moment ago, so the return itself is throttled away.
        assertEquals(0, remote.touchCalls)

        advanceTimeBy(16.minutes)
        runCurrent()
        assertEquals(1, remote.touchCalls)

        advanceTimeBy(16.minutes)
        runCurrent()
        assertEquals(2, remote.touchCalls)
    }

    @Test
    fun `leaving the foreground stops the ticker`() = runTest {
        val remote = FakeDeviceSessionRemote().apply { listResult = listOf(currentDto) }
        val liveUpdates = FakeLiveUpdates()
        repository(remote = remote, liveUpdates = liveUpdates, heartbeatInterval = 15.minutes)
        runCurrent()

        liveUpdates.enterForeground()
        runCurrent()
        advanceTimeBy(16.minutes)
        runCurrent()
        val beforeBackground = remote.touchCalls
        assertEquals(1, beforeBackground)

        liveUpdates.leaveForeground()
        runCurrent()
        advanceTimeBy(60.minutes)
        runCurrent()

        assertEquals(beforeBackground, remote.touchCalls)
    }

    private fun TestScope.repository(
        remote: FakeDeviceSessionRemote,
        owner: FakeOwner = FakeOwner("user-1"),
        clock: FakeClock = FakeClock(Instant.parse("2026-10-21T10:00:00Z")),
        liveUpdates: FakeLiveUpdates = FakeLiveUpdates(),
        sessionRepository: FakeSessionRepository = FakeSessionRepository(),
        mapError: (Throwable) -> DeviceSessionError = { it.toDeviceSessionError() },
        heartbeatInterval: Duration? = null,
        mlsOnboarding: MlsDeviceOnboarding? = null,
    ): SupabaseDeviceSessionRepository = SupabaseDeviceSessionRepository(
        remote = remote,
        owner = owner,
        identity = FakeDeviceIdentity,
        liveUpdates = liveUpdates,
        sessionRepository = sessionRepository,
        clock = clock,
        applicationScope = backgroundScope,
        ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        touchInterval = 5.minutes,
        heartbeatInterval = heartbeatInterval,
        mlsOnboarding = mlsOnboarding,
        mapError = mapError,
    )
}

private class FakeMlsOnboarding : MlsDeviceOnboarding {
    val calls = mutableListOf<Pair<String, String>>()
    override suspend fun afterRegisteredDeviceSession(
        ownerId: String, deviceId: String, now: Instant,
    ): MlsEnrollmentOutcome {
        calls += ownerId to deviceId
        return MlsEnrollmentOutcome.Available(1)
    }
}

private class FakeOwner(initialUserId: String?) : LocalDataOwner {
    override val userId: MutableStateFlow<String?> = MutableStateFlow(initialUserId)
}

private object FakeDeviceIdentity : DeviceIdentity {
    override fun deviceInfo(): LocalDeviceInfo = LocalDeviceInfo(
        deviceId = "installation-1",
        deviceName = "Pixel 8",
        platform = DevicePlatform.ANDROID,
        osVersion = "Android 16",
        appVersion = "1.4.0",
    )
}

private class FakeLiveUpdates : LiveUpdatesRepository {
    private val foreground = MutableStateFlow(false)
    override val isAppInForeground: StateFlow<Boolean> = foreground

    override fun setAppInForeground(isInForeground: Boolean) {
        foreground.value = isInForeground
    }

    /** Leaves the foreground first so the return is a change the repository hears about. */
    suspend fun enterForeground() {
        foreground.value = false
        yield()
        foreground.value = true
    }

    /** Goes to the background (home button, another app). */
    suspend fun leaveForeground() {
        foreground.value = false
    }
}

private class FakeSessionRepository : SessionRepository {
    override val authState: StateFlow<AuthState> = MutableStateFlow(AuthState.SignedOut)
    var signOutCalls: Int = 0

    override suspend fun signOut(): EmptyResult<AuthError> {
        signOutCalls++
        return AppResult.Success(Unit)
    }

    override suspend fun sendReauthenticationCode(): EmptyResult<AuthError> = AppResult.Success(Unit)
}

private class FakeClock(var current: Instant) : Clock {
    override fun now(): Instant = current
}

private class FakeDeviceSessionRemote : DeviceSessionRemoteDataSource {
    val signals = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    var listResult: List<DeviceSessionDto> = emptyList()
    var listFailure: Throwable? = null
    var registerCalls: Int = 0
    var registerFailure: Throwable? = null
    var touchCalls: Int = 0
    var revokeOthersCalls: Int = 0
    var revokeOthersResult: Int = 0
    val revokedIds: MutableList<String> = mutableListOf()

    override suspend fun listDeviceSessions(): List<DeviceSessionDto> {
        listFailure?.let { throw it }
        return listResult
    }

    override suspend fun registerDeviceSession(
        deviceId: String,
        deviceName: String,
        platform: String,
        osVersion: String?,
        appVersion: String?,
    ) {
        registerCalls++
        registerFailure?.let { throw it }
    }

    override suspend fun touchDeviceSession() {
        touchCalls++
    }

    override suspend fun revokeDeviceSession(deviceSessionId: String) {
        revokedIds += deviceSessionId
        listResult = listResult.filterNot { it.id == deviceSessionId }
    }

    override suspend fun revokeOtherDeviceSessions(): Int {
        revokeOthersCalls++
        listResult = listResult.filter { it.isCurrent }
        return revokeOthersResult
    }

    override fun observeDeviceSessionSignals(userId: String): Flow<Unit> = signals
}

private val currentDto = DeviceSessionDto(
    id = "current",
    deviceName = "Pixel 8",
    platform = "android",
    osVersion = "Android 16",
    appVersion = "1.4.0",
    createdAt = Instant.parse("2026-10-20T09:00:00Z"),
    lastSeenAt = Instant.parse("2026-10-21T10:00:00Z"),
    isCurrent = true,
)

private val otherDto = DeviceSessionDto(
    id = "other",
    deviceName = "MacBook Pro",
    platform = "desktop",
    osVersion = "Linux 6.8",
    createdAt = Instant.parse("2026-10-10T09:00:00Z"),
    lastSeenAt = Instant.parse("2026-10-20T21:00:00Z"),
)
