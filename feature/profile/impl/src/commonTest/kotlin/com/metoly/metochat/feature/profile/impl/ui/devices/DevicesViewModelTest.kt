@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui.devices

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.user.repository.DeviceSessionRepository
import com.metoly.metochat.core.domain.user.usecase.ObserveDeviceSessionsUseCase
import com.metoly.metochat.core.domain.user.usecase.RefreshDeviceSessionsUseCase
import com.metoly.metochat.core.domain.user.usecase.RevokeDeviceSessionUseCase
import com.metoly.metochat.core.domain.user.usecase.RevokeOtherDeviceSessionsUseCase
import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.model.user.DeviceSession
import com.metoly.metochat.core.model.user.DeviceSessionError
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.TimeZone

@OptIn(ExperimentalCoroutinesApi::class)
class DevicesViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val clock = FixedClock(Instant.parse("2026-10-21T10:00:00Z"))

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `lists the current device and the others`() = runTest {
        val harness = Harness().apply { sessions.value = listOf(currentSession, otherSession) }
        val viewModel = harness.createViewModel()

        collectState(viewModel)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals("Pixel 8", state.currentDevice?.name)
        assertEquals(listOf<String?>("MacBook Pro"), state.otherDevices.map { it.name })
        assertEquals("10 Oct 2026, 09:00", state.otherDevices.single().signedInAt)
        assertEquals("20 Oct 2026, 09:00", state.currentDevice?.signedInAt)
        assertFalse(state.isLoading)
        assertNull(state.loadError)
    }

    @Test
    fun `recovery revocation requires a fresh complete session list`() {
        val ready = DevicesUiState(isLoading = false)
        assertTrue(ready.canOfferRecoveryRevocation())
        assertFalse(ready.copy(isLoading = true).canOfferRecoveryRevocation())
        assertFalse(ready.copy(isRefreshing = true).canOfferRecoveryRevocation())
        assertFalse(ready.copy(loadError = DevicesLoadError.Network).canOfferRecoveryRevocation())
        assertFalse(ready.copy(isLoadErrorDismissed = true,
            loadError = DevicesLoadError.Network).canOfferRecoveryRevocation())
        assertFalse(ready.copy(revokingDeviceId = "some-session").canOfferRecoveryRevocation())
        val session = DeviceUi(id = "lost", name = "Pixel 8", platform = DevicePlatform.ANDROID,
            signedInAt = "10 Oct 2026, 09:00")
        val listed = ready.copy(devices = kotlinx.collections.immutable.persistentListOf(session))
        assertTrue(listed.canConfirmRecoveryRevocation(session))
        assertFalse(listed.canConfirmRecoveryRevocation(session.copy(id = "other")))
        assertFalse(listed.canConfirmRecoveryRevocation(session.copy(signedInAt = "11 Oct 2026, 09:00")))
        assertFalse(listed.canConfirmRecoveryRevocation(session.copy(isCurrent = true)))
        assertFalse(listed.canConfirmRecoveryRevocation(session.copy(signedInAt = null)))
        assertFalse(listed.copy(isRefreshing = true).canConfirmRecoveryRevocation(session))
    }

    @Test
    fun `matching device names do not infer which session to revoke`() = runTest {
        val earlier = otherSession.copy(id = "lost-android", deviceName = "Pixel 8",
            platform = DevicePlatform.ANDROID)
        val harness = Harness().apply { sessions.value = listOf(currentSession, earlier) }
        val viewModel = harness.createViewModel()
        collectState(viewModel)
        advanceUntilIdle()

        val other = viewModel.state.value.otherDevices.single()
        assertEquals(currentSession.deviceName, other.name)
        assertEquals("10 Oct 2026, 09:00", other.signedInAt)
        assertTrue(harness.revoked.isEmpty())
        viewModel.onAction(DevicesAction.SignOutClicked(other))
        runCurrent()
        assertEquals("lost-android", (viewModel.state.value.confirmation as DeviceRevocationConfirmation.One).device.id)
        assertTrue(harness.revoked.isEmpty(), "review alone never ends an auth session")
    }

    @Test
    fun `opening the screen refreshes the list`() = runTest {
        val harness = Harness().apply { sessions.value = listOf(currentSession) }
        val viewModel = harness.createViewModel()
        collectState(viewModel)

        viewModel.onAction(DevicesAction.Open)
        advanceUntilIdle()

        assertEquals(1, harness.refreshCalls)
    }

    @Test
    fun `this device is never offered for sign-out`() = runTest {
        val harness = Harness().apply { sessions.value = listOf(currentSession) }
        val viewModel = harness.createViewModel()
        collectState(viewModel)
        advanceUntilIdle()

        viewModel.onAction(DevicesAction.SignOutClicked(viewModel.state.value.devices.single()))
        runCurrent()

        assertNull(viewModel.state.value.confirmation)
        assertTrue(harness.revoked.isEmpty())
    }

    @Test
    fun `signing another device out asks first, then revokes it`() = runTest {
        val harness = Harness().apply { sessions.value = listOf(currentSession, otherSession) }
        val viewModel = harness.createViewModel()
        val effects = mutableListOf<DevicesEffect>()
        collectState(viewModel)
        backgroundScope.launch { viewModel.effects.collect { effects += it } }
        advanceUntilIdle()

        viewModel.onAction(DevicesAction.SignOutClicked(viewModel.state.value.otherDevices.single()))
        runCurrent()
        assertTrue(viewModel.state.value.confirmation is DeviceRevocationConfirmation.One)

        viewModel.onAction(DevicesAction.ConfirmationAccepted)
        advanceUntilIdle()

        assertEquals(listOf("other"), harness.revoked)
        assertEquals(listOf<DevicesEffect>(DevicesEffect.SignedOut("MacBook Pro")), effects)
    }

    @Test
    fun `signing all other devices out asks with the count and reports it`() = runTest {
        val harness = Harness().apply {
            sessions.value = listOf(currentSession, otherSession, laptopSession)
            revokeOthersResult = AppResult.Success(2)
        }
        val viewModel = harness.createViewModel()
        val effects = mutableListOf<DevicesEffect>()
        collectState(viewModel)
        backgroundScope.launch { viewModel.effects.collect { effects += it } }
        advanceUntilIdle()

        viewModel.onAction(DevicesAction.SignOutOthersClicked)
        runCurrent()
        assertEquals(DeviceRevocationConfirmation.Others(2), viewModel.state.value.confirmation)

        viewModel.onAction(DevicesAction.ConfirmationAccepted)
        advanceUntilIdle()

        assertEquals(1, harness.revokeOthersCalls)
        assertEquals(listOf<DevicesEffect>(DevicesEffect.OthersSignedOut(2)), effects)
    }

    @Test
    fun `a failed sign-out says so instead of changing the list`() = runTest {
        val harness = Harness().apply {
            sessions.value = listOf(currentSession, otherSession)
            revokeResult = AppResult.Failure(DeviceSessionError.Network)
        }
        val viewModel = harness.createViewModel()
        val effects = mutableListOf<DevicesEffect>()
        collectState(viewModel)
        backgroundScope.launch { viewModel.effects.collect { effects += it } }
        advanceUntilIdle()

        viewModel.onAction(DevicesAction.SignOutClicked(viewModel.state.value.otherDevices.single()))
        runCurrent()
        viewModel.onAction(DevicesAction.ConfirmationAccepted)
        advanceUntilIdle()

        assertEquals(listOf<DevicesEffect>(DevicesEffect.SignOutFailed), effects)
        assertEquals(2, viewModel.state.value.devices.size)
    }

    @Test
    fun `a failed bulk sign-out keeps the list and says so`() = runTest {
        val harness = Harness().apply {
            sessions.value = listOf(currentSession, otherSession)
        }
        val viewModel = harness.createViewModel()
        val effects = mutableListOf<DevicesEffect>()
        collectState(viewModel)
        backgroundScope.launch { viewModel.effects.collect { effects += it } }
        advanceUntilIdle()

        viewModel.onAction(DevicesAction.SignOutOthersClicked)
        runCurrent()
        viewModel.onAction(DevicesAction.ConfirmationAccepted)
        advanceUntilIdle()

        assertEquals(listOf<DevicesEffect>(DevicesEffect.OthersSignOutFailed), effects)
        assertEquals(2, viewModel.state.value.devices.size)
    }

    @Test
    fun `a session ended elsewhere signs this device out`() = runTest {
        val harness = Harness().apply {
            sessions.value = listOf(currentSession)
            refreshResult = AppResult.Failure(DeviceSessionError.SessionEnded)
        }
        val viewModel = harness.createViewModel()
        val effects = mutableListOf<DevicesEffect>()
        collectState(viewModel)
        backgroundScope.launch { viewModel.effects.collect { effects += it } }
        advanceUntilIdle()

        viewModel.onAction(DevicesAction.RefreshClicked)
        advanceUntilIdle()

        assertEquals(listOf<DevicesEffect>(DevicesEffect.SessionEnded), effects)
        assertEquals(DevicesLoadError.SessionEnded, viewModel.state.value.loadError)
    }

    @Test
    fun `a device unseen for more than a month is marked inactive`() = runTest {
        val harness = Harness().apply {
            sessions.value = listOf(currentSession, otherSession.copy(lastSeenAt = clock.now() - 40.days))
        }
        val viewModel = harness.createViewModel()
        collectState(viewModel)
        advanceUntilIdle()

        assertTrue(viewModel.state.value.otherDevices.single().isStale)
        assertFalse(viewModel.state.value.currentDevice?.isStale ?: true)
    }

    @Test
    fun `each age of a session is described in its own bucket`() = runTest {
        val now = clock.now()
        val harness = Harness().apply {
            sessions.value = listOf(
                currentSession,
                otherSession.copy(id = "now", lastSeenAt = now - 30.seconds),
                otherSession.copy(id = "minutes", lastSeenAt = now - 10.minutes),
                otherSession.copy(id = "hours", lastSeenAt = now - 5.hours),
                otherSession.copy(id = "yesterday", lastSeenAt = now - 26.hours),
                otherSession.copy(id = "days", lastSeenAt = now - 3.days),
                otherSession.copy(id = "weeks", lastSeenAt = now - 20.days),
            )
        }
        val viewModel = harness.createViewModel()
        collectState(viewModel)
        advanceUntilIdle()

        val activity = viewModel.state.value.otherDevices.associate { it.id to it.activity }
        assertEquals(DeviceActivityUi.Now, activity["now"])
        assertEquals(DeviceActivityUi.Minutes(10), activity["minutes"])
        assertEquals(DeviceActivityUi.Hours(5), activity["hours"])
        assertEquals(DeviceActivityUi.Yesterday, activity["yesterday"])
        assertEquals(DeviceActivityUi.Days(3), activity["days"])
        assertEquals(DeviceActivityUi.Weeks(2), activity["weeks"])
    }

    @Test
    fun `a session unseen for five weeks is inactive, whatever the relative time would say`() = runTest {
        val harness = Harness().apply {
            sessions.value = listOf(currentSession, otherSession.copy(lastSeenAt = clock.now() - 35.days))
        }
        val viewModel = harness.createViewModel()
        collectState(viewModel)
        advanceUntilIdle()

        assertTrue(viewModel.state.value.otherDevices.single().isStale)
    }

    @Test
    fun `a device that never reported a name carries none`() = runTest {
        val harness = Harness().apply {
            sessions.value = listOf(currentSession, otherSession.copy(deviceName = null))
        }
        val viewModel = harness.createViewModel()
        collectState(viewModel)
        advanceUntilIdle()

        // The screen localizes the neutral label; the state never holds an English noun.
        assertNull(viewModel.state.value.otherDevices.single().name)
    }

    @Test
    fun `dismissing the refresh error keeps the list marked as not current`() = runTest {
        val harness = Harness().apply {
            sessions.value = listOf(currentSession, otherSession)
            refreshResult = AppResult.Failure(DeviceSessionError.Network)
        }
        val viewModel = harness.createViewModel()
        collectState(viewModel)
        advanceUntilIdle()

        viewModel.onAction(DevicesAction.RefreshClicked)
        advanceUntilIdle()
        assertEquals(DevicesLoadError.Network, viewModel.state.value.loadError)

        viewModel.onAction(DevicesAction.LoadErrorDismissed)
        runCurrent()

        assertEquals(DevicesLoadError.Network, viewModel.state.value.loadError)
        assertTrue(viewModel.state.value.isLoadErrorDismissed)
        assertEquals(2, viewModel.state.value.devices.size)
    }

    @Test
    fun `a successful refresh clears the dismissed marker`() = runTest {
        val harness = Harness().apply {
            sessions.value = listOf(currentSession)
            refreshResult = AppResult.Failure(DeviceSessionError.Network)
        }
        val viewModel = harness.createViewModel()
        collectState(viewModel)
        advanceUntilIdle()

        viewModel.onAction(DevicesAction.RefreshClicked)
        advanceUntilIdle()
        viewModel.onAction(DevicesAction.LoadErrorDismissed)
        runCurrent()

        harness.refreshResult = AppResult.Success(Unit)
        viewModel.onAction(DevicesAction.RefreshClicked)
        advanceUntilIdle()

        assertNull(viewModel.state.value.loadError)
        assertFalse(viewModel.state.value.isLoadErrorDismissed)
    }

    private fun TestScope.collectState(viewModel: DevicesViewModel) {
        backgroundScope.launch { viewModel.state.collect {} }
    }

    private inner class Harness {
        val sessions = MutableStateFlow<List<DeviceSession>?>(null)
        var refreshCalls = 0
        var refreshResult: EmptyResult<DeviceSessionError> = AppResult.Success(Unit)
        var revokeResult: EmptyResult<DeviceSessionError> = AppResult.Success(Unit)
        var revokeOthersCalls = 0
        var revokeOthersResult: AppResult<Int, DeviceSessionError> = AppResult.Success(0)
        val revoked = mutableListOf<String>()

        private val repository = object : DeviceSessionRepository {
            override val sessions: StateFlow<List<DeviceSession>?> get() = this@Harness.sessions

            override suspend fun refresh(): EmptyResult<DeviceSessionError> {
                refreshCalls++
                return refreshResult
            }

            override suspend fun revoke(deviceSessionId: String): EmptyResult<DeviceSessionError> {
                revoked += deviceSessionId
                return revokeResult
            }

            override suspend fun revokeOthers(): AppResult<Int, DeviceSessionError> {
                revokeOthersCalls++
                return revokeOthersResult
            }
        }

        fun createViewModel(): DevicesViewModel = DevicesViewModel(
            observeDeviceSessions = ObserveDeviceSessionsUseCase(repository),
            refreshDeviceSessions = RefreshDeviceSessionsUseCase(repository),
            revokeDeviceSession = RevokeDeviceSessionUseCase(repository),
            revokeOtherDeviceSessions = RevokeOtherDeviceSessionsUseCase(repository),
            clock = clock,
            timeZone = { TimeZone.UTC },
        )
    }
}

private class FixedClock(private val instant: Instant) : Clock {
    override fun now(): Instant = instant
}

private val currentSession = DeviceSession(
    id = "current",
    deviceName = "Pixel 8",
    platform = DevicePlatform.ANDROID,
    osVersion = "Android 16",
    appVersion = "1.4.0",
    createdAt = Instant.parse("2026-10-20T09:00:00Z"),
    lastSeenAt = Instant.parse("2026-10-21T09:59:00Z"),
    isCurrent = true,
)

private val otherSession = DeviceSession(
    id = "other",
    deviceName = "MacBook Pro",
    platform = DevicePlatform.DESKTOP,
    osVersion = "Linux 6.8",
    createdAt = Instant.parse("2026-10-10T09:00:00Z"),
    lastSeenAt = Instant.parse("2026-10-21T07:00:00Z"),
)

private val laptopSession = DeviceSession(
    id = "laptop",
    deviceName = "Work laptop",
    platform = DevicePlatform.DESKTOP,
    createdAt = Instant.parse("2026-10-11T09:00:00Z"),
    lastSeenAt = Instant.parse("2026-10-20T18:00:00Z"),
)
