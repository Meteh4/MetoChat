@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui.devices

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.device.DeviceRevokeOutcome
import com.metoly.metochat.core.domain.device.DeviceSecurityCenter
import com.metoly.metochat.core.domain.device.DeviceSecuritySnapshot
import com.metoly.metochat.core.domain.device.MlsCommitRecoverySummary
import com.metoly.metochat.core.domain.device.MlsForkRecoverySummary
import com.metoly.metochat.core.domain.device.DeviceSecurityNotice
import com.metoly.metochat.core.domain.user.usecase.ObserveDeviceSessionsUseCase
import com.metoly.metochat.core.domain.user.usecase.RefreshDeviceSessionsUseCase
import com.metoly.metochat.core.domain.user.usecase.RevokeDeviceSessionUseCase
import com.metoly.metochat.core.domain.user.usecase.RevokeOtherDeviceSessionsUseCase
import com.metoly.metochat.core.domain.device.DeviceSecurityRow
import com.metoly.metochat.core.model.user.DeviceSession
import com.metoly.metochat.core.model.user.DeviceSessionError
import com.metoly.metochat.core.ui.time.MetoDateTimeFormatter
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil

/** How long the list is followed after the screen goes away (the app's convention). */
private const val STOP_TIMEOUT_MILLIS = 5_000L

/**
 * Where the account is signed in, and ending those sessions (ADR 0038).
 *
 * The list comes from the repository's flow, so a device appearing or disappearing (a sign-in on
 * another phone, a Realtime signal, this screen's own sign-out) needs no manual bookkeeping here.
 * The screen only owns what is being asked: which revocation is waiting for an answer, and which
 * one is on its way.
 *
 * Revoking this device is not offered by the screen — the Profile tab already has a Log out
 * button. If a row turns out to be this device's session anyway (a list that went stale), the
 * server has already deleted it: the repository's follow-up list answers `MC028` and the app signs
 * itself out, so no client-side guess about "which row am I" is needed here.
 */
internal class DevicesViewModel(
    observeDeviceSessions: ObserveDeviceSessionsUseCase,
    private val refreshDeviceSessions: RefreshDeviceSessionsUseCase,
    private val revokeDeviceSession: RevokeDeviceSessionUseCase,
    private val revokeOtherDeviceSessions: RevokeOtherDeviceSessionsUseCase,
    private val clock: Clock,
    private val deviceSecurityCenter: DeviceSecurityCenter? = null,
    private val timeZone: () -> TimeZone = { TimeZone.currentSystemDefault() },
) : ViewModel() {

    private val _effects = Channel<DevicesEffect>(Channel.BUFFERED)
    val effects: Flow<DevicesEffect> = _effects.receiveAsFlow()

    private val local = MutableStateFlow(LocalState())
    private val security = MutableStateFlow<DeviceSecuritySnapshot?>(null)

    val state: StateFlow<DevicesUiState> = combine(observeDeviceSessions(), local, security) { sessions, current, securitySnapshot ->
        val zone = timeZone()
        val now = clock.now()
        val today = MetoDateTimeFormatter.localDate(now, zone)
        DevicesUiState(
            devices = sessions.orEmpty().map { it.toUi(now, zone, today) }.toImmutableList(),
            isLoading = sessions == null && current.isLoading,
            isRefreshing = current.isRefreshing,
            loadError = current.loadError,
            confirmation = current.confirmation,
            revokingDeviceId = current.revokingDeviceId,
            securityActionDeviceId = current.securityActionDeviceId,
            isRevokingOthers = current.isRevokingOthers,
            isLoadErrorDismissed = current.isLoadErrorDismissed,
            securityRows = securitySnapshot?.rows.orEmpty().toImmutableList(),
            securityNotices = securitySnapshot?.notices.orEmpty().toImmutableList(),
            mlsForkIncidents = securitySnapshot?.mlsForkIncidents?.toImmutableList(),
            securityLoadError = securitySnapshot?.failureMessage,
            isSecurityLoading = securitySnapshot == null || current.isSecurityLoading,
            isRequestingMlsSelfUpdate = current.isRequestingMlsSelfUpdate,
            isRecoveringMlsGroups = current.isRecoveringMlsGroups,
            isRecoveringMlsFork = current.isRecoveringMlsFork,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        DevicesUiState(),
    )

    fun onAction(action: DevicesAction) {
        when (action) {
            DevicesAction.Open,
            DevicesAction.RefreshClicked,
            -> refresh()
            is DevicesAction.SignOutClicked -> askToSignOut(action.device)
            DevicesAction.SignOutOthersClicked -> askToSignOutOthers()
            DevicesAction.ConfirmationAccepted -> confirm()
            DevicesAction.ConfirmationDismissed -> local.update { it.copy(confirmation = null) }
            // The error stays in the state: a dismissed banner must not turn "not updated" into
            // "current", so the list keeps a quiet marker until a refresh succeeds.
            DevicesAction.LoadErrorDismissed -> local.update { it.copy(isLoadErrorDismissed = true) }
            DevicesAction.RequestImmediateMlsSelfUpdate -> requestImmediateMlsSelfUpdate()
            DevicesAction.RecoverRejectedMlsCommitsClicked -> askToRecoverMlsGroups()
            is DevicesAction.RecoverMlsForkClicked -> askToRecoverMlsFork(action.conversationId)
            is DevicesAction.ApproveSecurityNotice -> approveSecurityNotice(action.notice)
            is DevicesAction.RevokeDeviceClicked -> askToRevokeKeys(action.row)
        }
    }

    private fun refresh() {
        if (local.value.isRefreshing || local.value.isBusy) return
        local.update { it.copy(isRefreshing = true, isLoadErrorDismissed = false) }
        viewModelScope.launch {
            val result = refreshDeviceSessions()
            val failure = (result as? AppResult.Failure)?.error
            local.update {
                it.copy(
                    isRefreshing = false,
                    isLoading = false,
                    loadError = failure?.toLoadError(),
                    isLoadErrorDismissed = false,
                )
            }
            if (failure == DeviceSessionError.SessionEnded) {
                _effects.send(DevicesEffect.SessionEnded)
            }
            refreshSecurityDirectory()
        }
    }

    private fun refreshSecurityDirectory() {
        val center = deviceSecurityCenter ?: run {
            security.value = DeviceSecuritySnapshot(emptyList(), emptyList(), "Device security unavailable")
            return
        }
        local.update { it.copy(isSecurityLoading = true) }
        viewModelScope.launch {
            security.value = runCatching { center.load() }
                .getOrElse { failure -> DeviceSecuritySnapshot(emptyList(), emptyList(), failure.message ?: "Device security could not be loaded") }
            local.update { it.copy(isSecurityLoading = false) }
        }
    }

    private fun requestImmediateMlsSelfUpdate() {
        if (local.value.isBusy) return
        val center = deviceSecurityCenter
        if (center == null) {
            viewModelScope.launch { _effects.send(DevicesEffect.MlsSelfUpdateQueueFailed) }
            return
        }
        local.update { it.copy(isRequestingMlsSelfUpdate = true) }
        viewModelScope.launch {
            val queued = try {
                center.requestImmediateMlsSelfUpdateForJoinedGroups()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                false
            } finally {
                local.update { it.copy(isRequestingMlsSelfUpdate = false) }
            }
            _effects.send(
                if (queued) DevicesEffect.MlsSelfUpdateQueued else DevicesEffect.MlsSelfUpdateQueueFailed,
            )
        }
    }

    private fun askToRecoverMlsGroups() {
        if (local.value.isBusy) return
        local.update { it.copy(confirmation = DeviceRevocationConfirmation.MlsCommitRecovery) }
    }

    private fun askToRecoverMlsFork(conversationId: String) {
        if (local.value.isBusy) return
        local.update { it.copy(confirmation = DeviceRevocationConfirmation.MlsForkRecovery(conversationId)) }
    }

    private fun recoverMlsFork(conversationId: String) {
        if (local.value.isBusy) return
        local.update { it.copy(confirmation = null, isRecoveringMlsFork = true) }
        viewModelScope.launch {
            val summary = try {
                deviceSecurityCenter?.recoverMlsFork(conversationId) ?: MlsForkRecoverySummary()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                MlsForkRecoverySummary()
            }
            local.update { it.copy(isRecoveringMlsFork = false) }
            _effects.send(DevicesEffect.MlsForkRecoveryFinished(summary))
        }
    }

    private fun recoverRejectedMlsCommits() {
        if (local.value.isBusy) return
        local.update { it.copy(confirmation = null, isRecoveringMlsGroups = true) }
        viewModelScope.launch {
            val summary = try {
                deviceSecurityCenter?.recoverRejectedMlsCommitsForJoinedGroups()
                    ?: MlsCommitRecoverySummary(available = false, refused = 1)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                MlsCommitRecoverySummary(available = false, refused = 1)
            }
            local.update { it.copy(isRecoveringMlsGroups = false) }
            _effects.send(DevicesEffect.MlsCommitRecoveryFinished(summary))
        }
    }

    private fun approveSecurityNotice(notice: DeviceSecurityNotice) {
        if (notice.isAlarm) return
        val center = deviceSecurityCenter ?: return
        viewModelScope.launch {
            runCatching {
                center.approve(notice.deviceId, notice.keyVersion, notice.signingKeyFingerprint)
            }
            // A false response means the notice no longer matches what was displayed; either way, re-read before presenting another action.
            refreshSecurityDirectory()
        }
    }

    private fun askToSignOut(device: DeviceUi) {
        if (device.isCurrent || local.value.isBusy) return
        local.update { it.copy(confirmation = DeviceRevocationConfirmation.One(device)) }
    }

    private fun askToSignOutOthers() {
        val count = state.value.otherDevices.size
        if (count == 0 || local.value.isBusy) return
        local.update { it.copy(confirmation = DeviceRevocationConfirmation.Others(count)) }
    }

    private fun confirm() {
        when (val confirmation = local.value.confirmation) {
            null -> Unit
            is DeviceRevocationConfirmation.One -> revoke(confirmation.device)
            is DeviceRevocationConfirmation.Others -> revokeOthers()
            is DeviceRevocationConfirmation.KeyPackage -> revokeKeys(confirmation.row)
            DeviceRevocationConfirmation.MlsCommitRecovery -> recoverRejectedMlsCommits()
            is DeviceRevocationConfirmation.MlsForkRecovery -> recoverMlsFork(confirmation.conversationId)
        }
    }

    /**
     * Offers the key-revocation question. Two refusals are made here rather than sent to the server: the
     * current device (that is a logout decision, and the Profile tab owns it) and a row already out of
     * service (nothing left to retire). Both are the same predicate the directory row carries, so the screen
     * and this method cannot disagree about which row offers the action.
     */
    private fun askToRevokeKeys(row: DeviceSecurityRow) {
        if (!row.canBeRevoked || local.value.isBusy) return
        local.update { it.copy(confirmation = DeviceRevocationConfirmation.KeyPackage(row)) }
    }

    private fun revoke(device: DeviceUi) {
        local.update { it.copy(confirmation = null, revokingDeviceId = device.id) }
        viewModelScope.launch {
            val result = revokeDeviceSession(deviceSessionId = device.id)
            local.update { it.copy(revokingDeviceId = null) }
            when (result) {
                is AppResult.Success -> _effects.send(DevicesEffect.SignedOut(device.name))
                is AppResult.Failure -> when (result.error) {
                    DeviceSessionError.SessionEnded -> _effects.send(DevicesEffect.SessionEnded)
                    // Another device (or a double tap) ended it first: the wanted end state.
                    DeviceSessionError.NotFound -> _effects.send(DevicesEffect.SignedOut(device.name))
                    else -> _effects.send(DevicesEffect.SignOutFailed)
                }
            }
        }
    }

    private fun revokeKeys(row: DeviceSecurityRow) {
        val center = deviceSecurityCenter
        if (center == null) {
            local.update { it.copy(confirmation = null) }
            viewModelScope.launch { _effects.send(DevicesEffect.RevokeUnchanged(row.deviceId, DeviceRevokeOutcome.Unavailable)) }
            return
        }
        local.update { it.copy(confirmation = null, securityActionDeviceId = row.deviceId) }
        viewModelScope.launch {
            val outcome = center.revoke(row.deviceId, row.keyVersion)
            local.update { it.copy(securityActionDeviceId = null) }
            // Re-read before saying anything, whatever the outcome: the fresh directory row is the only place
            // the screen may learn whether the device is now out of service, and an unanswered request is
            // exactly the case where the list and the truth can differ.
            refreshSecurityDirectory()
            _effects.send(
                when (outcome) {
                    DeviceRevokeOutcome.Retired -> DevicesEffect.KeyDistributionStopped(row.deviceId)
                    else -> DevicesEffect.RevokeUnchanged(row.deviceId, outcome)
                },
            )
        }
    }

    private fun revokeOthers() {
        local.update { it.copy(confirmation = null, isRevokingOthers = true) }
        viewModelScope.launch {
            val result = revokeOtherDeviceSessions()
            local.update { it.copy(isRevokingOthers = false) }
            when (result) {
                is AppResult.Success -> _effects.send(DevicesEffect.OthersSignedOut(result.data))
                is AppResult.Failure -> if (result.error == DeviceSessionError.SessionEnded) {
                    _effects.send(DevicesEffect.SessionEnded)
                } else {
                    _effects.send(DevicesEffect.OthersSignOutFailed)
                }
            }
        }
    }
}

/** What the user is doing on the screen, separately from the list the repository owns. */
private data class LocalState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val loadError: DevicesLoadError? = null,
    val confirmation: DeviceRevocationConfirmation? = null,
    val revokingDeviceId: String? = null,
    val securityActionDeviceId: String? = null,
    val isRevokingOthers: Boolean = false,
    val isLoadErrorDismissed: Boolean = false,
    val isSecurityLoading: Boolean = false,
    val isRequestingMlsSelfUpdate: Boolean = false,
    val isRecoveringMlsGroups: Boolean = false,
    val isRecoveringMlsFork: Boolean = false,
) {
    val isBusy: Boolean get() = revokingDeviceId != null || isRevokingOthers || isRequestingMlsSelfUpdate || isRecoveringMlsGroups || isRecoveringMlsFork
}

private fun DeviceSession.toUi(now: Instant, timeZone: TimeZone, today: LocalDate): DeviceUi = DeviceUi(
    id = id,
    name = deviceName,
    platform = platform,
    osVersion = osVersion,
    appVersion = appVersion,
    activity = lastSeenAt.toActivity(now, timeZone, today),
    isCurrent = isCurrent,
    isStale = isStaleAt(now),
)

/**
 * How long ago the device was seen, in the coarsest unit that stays true.
 *
 * The first hour is measured, because "20 minutes ago" matters when the user has just signed in on
 * another phone; after that the calendar decides, so a session at 23:50 reads "Yesterday" at 00:30
 * rather than "1 hour ago".
 */
private fun Instant.toActivity(now: Instant, timeZone: TimeZone, today: LocalDate): DeviceActivityUi {
    val elapsed = now - this
    if (elapsed < 1.hours) {
        val minutes = elapsed.inWholeMinutes.toInt().coerceAtLeast(1)
        return if (elapsed < 2.minutes) DeviceActivityUi.Now else DeviceActivityUi.Minutes(minutes)
    }
    val date = MetoDateTimeFormatter.localDate(this, timeZone)
    val daysAgo = date.daysUntil(today)
    return when {
        daysAgo <= 0 -> DeviceActivityUi.Hours(elapsed.inWholeHours.toInt())
        daysAgo == 1 -> DeviceActivityUi.Yesterday
        daysAgo < 7 -> DeviceActivityUi.Days(daysAgo)
        // Weeks up to the month after which the row says "Inactive" instead.
        else -> DeviceActivityUi.Weeks(daysAgo / 7)
    }
}

private fun DeviceSessionError.toLoadError(): DevicesLoadError = when (this) {
    DeviceSessionError.Network -> DevicesLoadError.Network
    DeviceSessionError.SessionEnded,
    DeviceSessionError.SessionExpired,
    -> DevicesLoadError.SessionEnded
    DeviceSessionError.NotFound,
    DeviceSessionError.Unknown,
    -> DevicesLoadError.Unknown
}
