@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui.devices

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.device.DeviceRevokeOutcome
import com.metoly.metochat.core.domain.device.DeviceSecurityCenter
import com.metoly.metochat.core.domain.device.DeviceSecuritySnapshot
import com.metoly.metochat.core.domain.device.DeviceSecurityRow
import com.metoly.metochat.core.domain.device.MlsCommitRecoverySummary
import com.metoly.metochat.core.domain.device.MlsForkIncident
import com.metoly.metochat.core.domain.device.MlsForkRecoveryStatus
import com.metoly.metochat.core.domain.device.MlsForkRecoverySummary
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
        assertFalse(state.isLoading)
        assertNull(state.loadError)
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
    fun `suspected compromise requests joined group self-updates and reports queued not completed`() = runTest {
        val center = FakeSecurityCenter(DeviceRevokeOutcome.Retired)
        val harness = Harness().apply { securityCenter = center }
        val viewModel = harness.createViewModel()
        val effects = mutableListOf<DevicesEffect>()
        collectState(viewModel)
        backgroundScope.launch { viewModel.effects.collect { effects += it } }

        viewModel.onAction(DevicesAction.RequestImmediateMlsSelfUpdate)
        advanceUntilIdle()

        assertEquals(1, center.selfUpdateRequests)
        assertEquals<List<DevicesEffect>>(listOf(DevicesEffect.MlsSelfUpdateQueued), effects)
        assertFalse(viewModel.state.value.isRequestingMlsSelfUpdate)
    }

    @Test
    fun `persisted local fork suspicion is exposed in the security screen state`() = runTest {
        val incident = MlsForkIncident("conversation-private-id", 9L, 2, 123L)
        val center = FakeSecurityCenter(
            outcome = DeviceRevokeOutcome.Retired,
            mlsForkIncidents = listOf(incident),
        )
        val harness = Harness().apply { securityCenter = center }
        val viewModel = harness.createViewModel()
        collectState(viewModel)
        viewModel.onAction(DevicesAction.Open)
        advanceUntilIdle()

        // Explicit T: kotlin.test's @OnlyInputTypes cannot unify List with ImmutableList?.
        assertEquals<List<MlsForkIncident>?>(listOf(incident), viewModel.state.value.mlsForkIncidents)
    }

    @Test
    fun `unreadable protected fork status remains unknown after security load`() = runTest {
        val center = FakeSecurityCenter(outcome = DeviceRevokeOutcome.Retired, mlsForkIncidents = null)
        val harness = Harness().apply { securityCenter = center }
        val viewModel = harness.createViewModel()
        collectState(viewModel)

        viewModel.onAction(DevicesAction.Open)
        advanceUntilIdle()

        assertFalse(viewModel.state.value.isSecurityLoading)
        assertNull(viewModel.state.value.securityLoadError)
        assertNull(viewModel.state.value.mlsForkIncidents)
    }

    @Test
    fun `recovery requires a separate confirmation before requesting supersede`() = runTest {
        val summary = MlsCommitRecoverySummary(eligibleGroups = 2, recovered = 1, noRejectedCommit = 1)
        val center = FakeSecurityCenter(DeviceRevokeOutcome.Retired, recoverySummary = summary)
        val harness = Harness().apply { securityCenter = center }
        val viewModel = harness.createViewModel()
        val effects = mutableListOf<DevicesEffect>()
        collectState(viewModel)
        backgroundScope.launch { viewModel.effects.collect { effects += it } }

        viewModel.onAction(DevicesAction.RecoverRejectedMlsCommitsClicked)
        runCurrent()
        assertEquals(DeviceRevocationConfirmation.MlsCommitRecovery, viewModel.state.value.confirmation)
        assertEquals(0, center.recoveryRequests)

        viewModel.onAction(DevicesAction.ConfirmationAccepted)
        advanceUntilIdle()
        assertEquals(1, center.recoveryRequests)
        assertEquals<List<DevicesEffect>>(listOf(DevicesEffect.MlsCommitRecoveryFinished(summary)), effects)
        assertFalse(viewModel.state.value.isRecoveringMlsGroups)
    }

    @Test
    fun `fork recovery requires a separate confirmation and reports its verdict`() = runTest {
        val summary = MlsForkRecoverySummary(status = MlsForkRecoveryStatus.Recovered, attemptsStarted = 1)
        val center = FakeSecurityCenter(DeviceRevokeOutcome.Retired, forkSummary = summary)
        val harness = Harness().apply { securityCenter = center }
        val viewModel = harness.createViewModel()
        val effects = mutableListOf<DevicesEffect>()
        collectState(viewModel)
        backgroundScope.launch { viewModel.effects.collect { effects += it } }

        viewModel.onAction(DevicesAction.RecoverMlsForkClicked("conv-1"))
        runCurrent()
        assertEquals(DeviceRevocationConfirmation.MlsForkRecovery("conv-1"), viewModel.state.value.confirmation)
        assertEquals(0, center.forkRecoveryRequests)

        viewModel.onAction(DevicesAction.ConfirmationAccepted)
        advanceUntilIdle()
        assertEquals(listOf("conv-1"), center.forkRecoveryConversations)
        assertEquals<List<DevicesEffect>>(listOf(DevicesEffect.MlsForkRecoveryFinished(summary)), effects)
        assertFalse(viewModel.state.value.isRecoveringMlsFork)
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
    fun `revoking keys asks first, writes once, and re-reads before saying anything`() = runTest {
        val center = FakeSecurityCenter(outcome = DeviceRevokeOutcome.Retired)
        val harness = Harness().apply {
            sessions.value = listOf(currentSession, otherSession)
            securityCenter = center
        }
        val viewModel = harness.createViewModel()
        val effects = mutableListOf<DevicesEffect>()
        collectState(viewModel)
        backgroundScope.launch { viewModel.effects.collect { effects += it } }
        advanceUntilIdle()

        viewModel.onAction(DevicesAction.RevokeDeviceClicked(center.load().rows.first { !it.isCurrentDevice }))
        runCurrent()
        assertTrue(viewModel.state.value.confirmation is DeviceRevocationConfirmation.KeyPackage)
        assertEquals(0, center.revokeCalls.size, "the question must not write")

        val loadsBefore = center.loadCalls.size
        viewModel.onAction(DevicesAction.ConfirmationAccepted)
        advanceUntilIdle()

        assertEquals(listOf("other" to 2), center.revokeCalls, "the write must name the version on screen")
        assertEquals(1, center.loadCalls.size - loadsBefore, "the screen may only speak from a fresh directory read")
        assertEquals(listOf<DevicesEffect>(DevicesEffect.KeyDistributionStopped(center.lastDeviceId)), effects)
    }

    @Test
    fun `an unanswered revoke is never reported as a revocation`() = runTest {
        // The one case the copy has to survive: the request went out and no answer came back. Nothing here is
        // allowed to say the device was revoked, and nothing is allowed to say it was not.
        val center = FakeSecurityCenter(outcome = DeviceRevokeOutcome.Unavailable)
        val harness = Harness().apply {
            sessions.value = listOf(currentSession, otherSession)
            securityCenter = center
        }
        val viewModel = harness.createViewModel()
        val effects = mutableListOf<DevicesEffect>()
        collectState(viewModel)
        backgroundScope.launch { viewModel.effects.collect { effects += it } }
        advanceUntilIdle()

        val before = center.loadCalls.size
        viewModel.onAction(DevicesAction.RevokeDeviceClicked(center.load().rows.first { !it.isCurrentDevice }))
        val loadsAsked = center.loadCalls.size - before
        viewModel.onAction(DevicesAction.ConfirmationAccepted)
        advanceUntilIdle()

        assertEquals(1, center.revokeCalls.size)
        assertEquals(1, center.loadCalls.size - loadsAsked, "even an unanswered request re-reads: the list is the only evidence")
        assertEquals(
            listOf<DevicesEffect>(DevicesEffect.RevokeUnchanged(center.lastDeviceId, DeviceRevokeOutcome.Unavailable)),
            effects,
        )
    }

    @Test
    fun `this installation is never offered as revocable`() = runTest {
        val center = FakeSecurityCenter(outcome = DeviceRevokeOutcome.Retired, currentIsRevocable = false)
        val harness = Harness().apply {
            sessions.value = listOf(currentSession, otherSession)
            securityCenter = center
        }
        val viewModel = harness.createViewModel()
        collectState(viewModel)
        advanceUntilIdle()

        viewModel.onAction(DevicesAction.RevokeDeviceClicked(center.load().rows.first { it.isCurrentDevice }))
        runCurrent()

        assertNull(viewModel.state.value.confirmation, "a row the model says is not revocable must not open a dialog")
        assertEquals(0, center.revokeCalls.size)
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
            // The failure has to be injected for the sentence "a failed bulk sign-out" to be about anything.
            // Without it the harness answers Success(0), the view model reports OthersSignedOut(0), and the
            // assertion below compares a name against a different event -- red since the default was introduced,
            // and red for reasons that have nothing to do with the code under test. The assertion is untouched.
            revokeOthersResult = AppResult.Failure(DeviceSessionError.Unknown)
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

    /** A directory that answers whatever the outcome under test says, and counts what it was asked to do. */
    private class FakeSecurityCenter(
        private val outcome: DeviceRevokeOutcome,
        private val currentIsRevocable: Boolean = true,
        private val recoverySummary: MlsCommitRecoverySummary = MlsCommitRecoverySummary(available = false, refused = 1),
        private val mlsForkIncidents: List<MlsForkIncident>? = null,
        private val forkSummary: MlsForkRecoverySummary = MlsForkRecoverySummary(),
    ) : DeviceSecurityCenter {
        val loadCalls = mutableListOf<Unit>()
        val revokeCalls = mutableListOf<Pair<String, Int>>()
        var lastDeviceId: String = "other"
        var selfUpdateRequests: Int = 0
        var recoveryRequests: Int = 0
        var forkRecoveryRequests: Int = 0
        val forkRecoveryConversations = mutableListOf<String>()

        override suspend fun requestImmediateMlsSelfUpdateForJoinedGroups(): Boolean {
            selfUpdateRequests++
            return true
        }

        override suspend fun recoverRejectedMlsCommitsForJoinedGroups(): MlsCommitRecoverySummary {
            recoveryRequests++
            return recoverySummary
        }

        override suspend fun recoverMlsFork(conversationId: String): MlsForkRecoverySummary {
            forkRecoveryRequests++
            forkRecoveryConversations += conversationId
            return forkSummary
        }

        override suspend fun load(): DeviceSecuritySnapshot {
            loadCalls += Unit
            return DeviceSecuritySnapshot(
            mlsForkIncidents = mlsForkIncidents,
            rows = listOf(
                DeviceSecurityRow(
                    deviceId = "current",
                    isCurrentDevice = true,
                    keyVersion = 1,
                    signingKeyFingerprint = "SHA256:MINE",
                    assuranceLabelKey = "security.banner.verified",
                    maySendSensitive = true,
                    canReceive = true,
                    canBeRevoked = currentIsRevocable,
                    lifecycleLabel = "Active",
                    isVerified = true,
                ),
                DeviceSecurityRow(
                    deviceId = "other",
                    isCurrentDevice = false,
                    keyVersion = 2,
                    signingKeyFingerprint = "SHA256:OTHER",
                    assuranceLabelKey = "security.banner.unverified",
                    maySendSensitive = false,
                    canReceive = true,
                    canBeRevoked = true,
                    lifecycleLabel = "Active",
                    isVerified = false,
                ),
            ),
            notices = emptyList(),
        )
        }

        override suspend fun approve(deviceId: String, keyVersion: Int, signingKeyFingerprint: String): Boolean = true

        override suspend fun revoke(deviceId: String, keyVersion: Int): DeviceRevokeOutcome {
            revokeCalls += deviceId to keyVersion
            lastDeviceId = deviceId
            return outcome
        }
    }

    private inner class Harness {
        val sessions = MutableStateFlow<List<DeviceSession>?>(null)
        var refreshCalls = 0
        var refreshResult: EmptyResult<DeviceSessionError> = AppResult.Success(Unit)
        var revokeResult: EmptyResult<DeviceSessionError> = AppResult.Success(Unit)
        var revokeOthersCalls = 0
        var revokeOthersResult: AppResult<Int, DeviceSessionError> = AppResult.Success(0)
        val revoked = mutableListOf<String>()
        var securityCenter: DeviceSecurityCenter? = null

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
            deviceSecurityCenter = securityCenter,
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
