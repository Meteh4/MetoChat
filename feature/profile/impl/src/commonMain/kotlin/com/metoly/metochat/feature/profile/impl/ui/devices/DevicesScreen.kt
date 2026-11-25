@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui.devices

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.MetoAlertDialog
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassIconButton
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.component.MetoGlassTitlePill
import com.metoly.metochat.core.designsystem.component.MetoDialogAction
import com.metoly.metochat.core.designsystem.component.MetoEmptyState
import com.metoly.metochat.core.designsystem.component.MetoErrorBanner
import com.metoly.metochat.core.designsystem.component.MetoLoadingIndicator
import com.metoly.metochat.core.designsystem.component.MetoSecondaryButton
import com.metoly.metochat.core.designsystem.component.MetoSectionCaption
import com.metoly.metochat.core.designsystem.component.MetoToastHost
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.domain.device.DeviceSecurityRow
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.profile_action_cancel
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_activity_days
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_activity_hours
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_activity_minutes
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_activity_now
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_activity_weeks
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_activity_yesterday
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_app_version
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_confirm_action
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_confirm_one_body
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_confirm_one_title
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_confirm_others_body
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_confirm_others_title
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_count_badge
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_current_badge
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_current_section
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_empty_body
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_empty_title
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_error_network
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_error_title
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_error_session_ended
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_error_unknown
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_inactive
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_loading
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_name_unknown
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_no_others
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_not_updated
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_other_section
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_platform_android
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_platform_desktop
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_platform_ios
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_platform_unknown
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_title
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_hint
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_self_update
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_self_update_failed
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_self_update_hint
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_self_update_queued
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_mls_recovery_body
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_mls_fork_incident
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_mls_fork_status_unavailable
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_mls_recovery_button
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_mls_recovery_confirm
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_mls_recovery_empty
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_mls_recovery_failed
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_mls_recovery_none
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_mls_recovery_partial
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_mls_recovery_success
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_mls_recovery_title
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_mls_fork_recover_button
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_mls_fork_recovery_body
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_mls_fork_recovery_confirm
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_mls_fork_recovery_failed
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_mls_fork_recovery_stopped
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_mls_fork_recovery_title
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_mls_fork_recovery_unavailable
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_mls_fork_recovered
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_mls_fork_no_verdict
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_current
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_other
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_key_version
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_can_send
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_cannot_send
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_can_receive
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_not_recipient
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_first_contact
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_unverified
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_change
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_rollback
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_verified
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_state_pending
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_state_active
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_state_revoked
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_state_replaced
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_state_legacy
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_notice_title
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_notice_alarm
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_review_hint
import com.metoly.metochat.core.domain.device.DeviceRevokeOutcome
import com.metoly.metochat.core.domain.device.MlsForkRecoveryStatus
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_approve
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_revoke
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_revoke_body
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_revoke_confirm
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_revoke_not_eligible_toast
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_revoke_title
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_revoke_unauthenticated_toast
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_revoke_unavailable_toast
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_revoked_toast
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_retry
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_load_error
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_security_empty
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_retry
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_session_ended_toast
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_sign_out
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_sign_out_description
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_sign_out_failed_toast
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_sign_out_others_failed_toast
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_sign_out_others
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_signed_out_others_none_toast
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_signed_out_others_toast
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_signed_out_toast
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_title
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_overview_title
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_overview_hint
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_overview_count
import com.metoly.metochat.feature.profile.impl.resources.storage_back
import com.metoly.metochat.feature.profile.impl.ui.ProfileSectionColors
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

/** The faint wash behind the "This device" badge: enough to group it, not to shout. */
private const val BADGE_FILL_ALPHA = 0.12f

/** Material's disabled content alpha, used where a slot paints its own color (the bulk icon). */
private const val DISABLED_CONTENT_ALPHA = 0.38f

/** Every device the account is signed in on, and signing them out remotely (ADR 0038). */
@Composable
internal fun DevicesDestination(
    onBack: () -> Unit,
    viewModel: DevicesViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val toastState = rememberMetoToastState()
    val scope = rememberCoroutineScope()
    // Opening the screen asks the server again: a security list must not show a stale answer.
    LaunchedEffect(Unit) { viewModel.onAction(DevicesAction.Open) }
    val noneToSignOut = stringResource(Res.string.profile_devices_signed_out_others_none_toast)
    val signOutFailed = stringResource(Res.string.profile_devices_sign_out_failed_toast)
    val othersSignOutFailed = stringResource(Res.string.profile_devices_sign_out_others_failed_toast)
    val sessionEnded = stringResource(Res.string.profile_devices_session_ended_toast)
    val keyRevoked = stringResource(Res.string.profile_devices_security_revoked_toast)
    val selfUpdateQueued = stringResource(Res.string.profile_devices_security_self_update_queued)
    val selfUpdateFailed = stringResource(Res.string.profile_devices_security_self_update_failed)
    val recoveryNone = stringResource(Res.string.profile_devices_mls_recovery_none)
    val recoveryEmpty = stringResource(Res.string.profile_devices_mls_recovery_empty)
    val recoveryFailed = stringResource(Res.string.profile_devices_mls_recovery_failed)
    val forkRecovered = stringResource(Res.string.profile_devices_mls_fork_recovered)
    val forkRecoveryFailed = stringResource(Res.string.profile_devices_mls_fork_recovery_failed)
    val forkNoVerdict = stringResource(Res.string.profile_devices_mls_fork_no_verdict)
    val forkRecoveryStopped = stringResource(Res.string.profile_devices_mls_fork_recovery_stopped)
    val forkRecoveryUnavailable = stringResource(Res.string.profile_devices_mls_fork_recovery_unavailable)
    val revokeNotEligible = stringResource(Res.string.profile_devices_security_revoke_not_eligible_toast)
    val revokeUnavailable = stringResource(Res.string.profile_devices_security_revoke_unavailable_toast)
    val revokeUnauthenticated = stringResource(Res.string.profile_devices_security_revoke_unauthenticated_toast)
    val unnamedDevice = stringResource(Res.string.profile_devices_name_unknown)

    ObserveAsEvents(viewModel.effects) { effect ->
        when (effect) {
            is DevicesEffect.SignedOut -> scope.launch {
                toastState.show(
                    getString(
                        Res.string.profile_devices_signed_out_toast,
                        effect.deviceName ?: unnamedDevice,
                    ),
                    MetoToastKind.Success,
                )
            }
            // The count is the server's tally of ended sessions, not the rows on screen: a device
            // that signed in after the list was fetched is ended too (review R-16).
            is DevicesEffect.OthersSignedOut -> scope.launch {
                val message = if (effect.count == 0) {
                    noneToSignOut
                } else {
                    getPluralString(Res.plurals.profile_devices_signed_out_others_toast, effect.count, effect.count)
                }
                toastState.show(message, MetoToastKind.Success)
            }
            DevicesEffect.SignOutFailed -> scope.launch { toastState.show(signOutFailed, MetoToastKind.Error) }
            DevicesEffect.OthersSignOutFailed ->
                scope.launch { toastState.show(othersSignOutFailed, MetoToastKind.Error) }
            DevicesEffect.SessionEnded -> scope.launch { toastState.show(sessionEnded, MetoToastKind.Error) }
            is DevicesEffect.KeyDistributionStopped -> scope.launch {
                toastState.show(keyRevoked, MetoToastKind.Success)
            }
            // Each reason gets its own sentence, because they are different facts: "nothing matched", "no
            // session", and "no answer" must not collapse into one generic failure, and none of them may say
            // the device was removed from anything.
            DevicesEffect.MlsSelfUpdateQueued -> scope.launch {
                toastState.show(selfUpdateQueued, MetoToastKind.Success)
            }
            DevicesEffect.MlsSelfUpdateQueueFailed -> scope.launch {
                toastState.show(selfUpdateFailed, MetoToastKind.Error)
            }
            is DevicesEffect.MlsCommitRecoveryFinished -> scope.launch {
                val summary = effect.summary
                val message = when {
                    !summary.available -> recoveryFailed
                    summary.eligibleGroups == 0 -> recoveryEmpty
                    summary.recovered == 0 && summary.refused == 0 -> recoveryNone
                    summary.recovered == 0 -> recoveryFailed
                    summary.refused == 0 -> getString(
                        Res.string.profile_devices_mls_recovery_success,
                        summary.recovered,
                    )
                    else -> getString(
                        Res.string.profile_devices_mls_recovery_partial,
                        summary.recovered,
                        summary.refused,
                    )
                }
                val kind = when {
                    summary.recovered > 0 -> MetoToastKind.Success
                    summary.refused == 0 -> MetoToastKind.Info
                    else -> MetoToastKind.Error
                }
                toastState.show(message, kind)
            }
            is DevicesEffect.MlsForkRecoveryFinished -> scope.launch {
                val status = effect.summary.status
                val message = when (status) {
                    MlsForkRecoveryStatus.Recovered -> forkRecovered
                    MlsForkRecoveryStatus.Failed -> forkRecoveryFailed
                    MlsForkRecoveryStatus.NotSuspected -> forkNoVerdict
                    MlsForkRecoveryStatus.Stopped -> forkRecoveryStopped
                    MlsForkRecoveryStatus.Unavailable -> forkRecoveryUnavailable
                }
                // Only a committed recovery is a success; every other verdict leaves the
                // conversation blocked, so the toast colour never overstates what happened.
                val kind = when (status) {
                    MlsForkRecoveryStatus.Recovered -> MetoToastKind.Success
                    MlsForkRecoveryStatus.NotSuspected, MlsForkRecoveryStatus.Stopped -> MetoToastKind.Info
                    MlsForkRecoveryStatus.Failed, MlsForkRecoveryStatus.Unavailable -> MetoToastKind.Error
                }
                toastState.show(message, kind)
            }
            is DevicesEffect.RevokeUnchanged -> scope.launch {
                val message = when (effect.reason) {
                    DeviceRevokeOutcome.NotEligible -> revokeNotEligible
                    DeviceRevokeOutcome.NotAuthenticated -> revokeUnauthenticated
                    DeviceRevokeOutcome.Unavailable, DeviceRevokeOutcome.Retired -> revokeUnavailable
                }
                // Every one of these is an Error rather than a neutral note: nothing was achieved. The
                // difference between them lives in the sentence, not in the colour.
                toastState.show(message, MetoToastKind.Error)
            }
        }
    }

    DevicesContent(
        state = state,
        toastState = toastState,
        onAction = viewModel::onAction,
        onBack = onBack,
    )
}

/**
 * The signed-in devices: this one first, then the others with how recently each was seen and its
 * own Sign out action, then the one-tap way to end all of them at once.
 */
@Composable
internal fun DevicesContent(
    state: DevicesUiState,
    toastState: MetoToastState,
    onAction: (DevicesAction) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val backdrop = rememberMetoBackdropState()
    var topBarHeight by remember { mutableIntStateOf(0) }
    val topInset = with(LocalDensity.current) { topBarHeight.toDp() }
    Scaffold(modifier = modifier.fillMaxSize()) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            val contentModifier = Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = MetoSpacing.formMaxWidth)
                .fillMaxSize()
                .metoBackdropSource(backdrop)
            when {
                state.devices.isEmpty() && state.isLoading -> LoadingDevices(modifier = contentModifier)
                state.devices.isEmpty() && state.loadError != null ->
                    UnloadedDevices(state = state, onAction = onAction, modifier = contentModifier)
                state.devices.isEmpty() -> NoDevices(modifier = contentModifier)
                else -> DevicesList(state = state, onAction = onAction, topInset = topInset, modifier = contentModifier)
            }
            CompositionLocalProvider(LocalMetoBackdropState provides backdrop) {
                DevicesTopBar(
                    onBack = onBack,
                    modifier = Modifier.align(Alignment.TopCenter).widthIn(max = MetoSpacing.formMaxWidth)
                        .onSizeChanged { topBarHeight = it.height },
                )
                MetoToastHost(
                    state = toastState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.xl),
                )
            }
        }
    }
    DevicesConfirmation(state = state, onAction = onAction)
}

@Composable
private fun DevicesTopBar(onBack: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MetoGlassIconButton(onClick = onBack, tint = MetoGlassDefaults.chromeTint) {
            Icon(painterResource(MetoIcons.ArrowBack), contentDescription = stringResource(Res.string.storage_back))
        }
        MetoGlassTitlePill(title = stringResource(Res.string.profile_devices_title), modifier = Modifier.weight(1f))
    }
}

@Composable
private fun LoadingDevices(modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        MetoLoadingIndicator(label = stringResource(Res.string.profile_devices_loading))
    }
}

@Composable
private fun NoDevices(modifier: Modifier = Modifier) {
    Box(modifier = modifier.padding(MetoSpacing.xl), contentAlignment = Alignment.Center) {
        MetoEmptyState(
            icon = MetoIcons.Devices,
            title = stringResource(Res.string.profile_devices_empty_title),
            body = stringResource(Res.string.profile_devices_empty_body),
            tint = ProfileSectionColors.Security,
        )
    }
}

/**
 * Nothing arrived: the failure is the whole screen, not a banner over a list, so it is a state of
 * its own with its retry — dismissing it would otherwise claim there are no devices.
 */
@Composable
private fun UnloadedDevices(
    state: DevicesUiState,
    onAction: (DevicesAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.padding(MetoSpacing.xl), contentAlignment = Alignment.Center) {
        MetoEmptyState(
            icon = MetoIcons.Devices,
            title = stringResource(Res.string.profile_devices_error_title),
            body = state.loadError.message(),
            tint = MaterialTheme.colorScheme.error,
            action = {
                MetoSecondaryButton(
                    text = stringResource(Res.string.profile_devices_retry),
                    onClick = { onAction(DevicesAction.RefreshClicked) },
                    loading = state.isRefreshing,
                )
            },
        )
    }
}

@Composable
private fun DevicesList(
    state: DevicesUiState,
    onAction: (DevicesAction) -> Unit,
    topInset: Dp,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(start = MetoSpacing.lg, end = MetoSpacing.lg,
            top = topInset + MetoSpacing.sm, bottom = MetoSpacing.xl),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        if (state.loadError != null && !state.isLoadErrorDismissed) {
            item(key = "load-error", contentType = "error") {
                DevicesLoadError(state = state, onAction = onAction)
            }
        } else if (state.loadError != null) {
            // Dismissed, but the list is still the old answer: a quiet marker, not silence.
            item(key = "stale-notice", contentType = "notice") {
                NotUpToDate(state = state, onAction = onAction)
            }
        }
        item(key = "overview", contentType = "overview") {
            DevicesOverview(count = state.devices.size)
        }
        state.currentDevice?.let { current ->
            item(key = "current-caption", contentType = "caption") {
                MetoSectionCaption(stringResource(Res.string.profile_devices_current_section))
            }
            item(key = "current", contentType = "current") {
                DeviceTile(device = current, isBusy = false, onAction = onAction)
            }
        }
        item(key = "others-caption", contentType = "caption") {
            OthersCaption(count = state.otherDevices.size)
        }
        if (state.otherDevices.isEmpty()) {
            item(key = "no-others", contentType = "empty") {
                Text(
                    text = stringResource(Res.string.profile_devices_no_others),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = MetoSpacing.xs, top = MetoSpacing.xs),
                )
            }
        } else {
            items(
                items = state.otherDevices,
                key = { device -> device.id },
                contentType = { "device" },
            ) { device ->
                DeviceTile(
                    device = device,
                    isBusy = state.isBusy,
                    isRevoking = state.revokingDeviceId == device.id,
                    onAction = onAction,
                )
            }
        }
        item(key = "sign-out-others", contentType = "action") {
            val canSignOutOthers = state.otherDevices.isNotEmpty() && !state.isBusy
            MetoSecondaryButton(
                text = stringResource(Res.string.profile_devices_sign_out_others),
                onClick = { onAction(DevicesAction.SignOutOthersClicked) },
                modifier = Modifier.fillMaxWidth().padding(top = MetoSpacing.md),
                enabled = canSignOutOthers,
                loading = state.isRevokingOthers,
                icon = {
                    Icon(
                        painter = painterResource(MetoIcons.Logout),
                        contentDescription = null,
                        // The slot paints itself, so it follows the button's disabled state too.
                        tint = MaterialTheme.colorScheme.error.copy(
                            alpha = if (canSignOutOthers) 1f else DISABLED_CONTENT_ALPHA,
                        ),
                    )
                },
            )
        }
        item(key = "e2ee-security", contentType = "security") {
            DeviceSecuritySection(state = state, onAction = onAction)
        }
    }
}

/** The MLS directory and review queue, deliberately separate from sign-in sessions. */
@Composable
private fun DeviceSecuritySection(state: DevicesUiState, onAction: (DevicesAction) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
        MetoSectionCaption(stringResource(Res.string.profile_devices_security_title))
        Text(
            text = stringResource(Res.string.profile_devices_security_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = stringResource(Res.string.profile_devices_security_self_update_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!state.isSecurityLoading && state.securityLoadError == null && state.mlsForkIncidents == null) {
            Text(
                text = stringResource(Res.string.profile_devices_mls_fork_status_unavailable),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        state.mlsForkIncidents.orEmpty().forEach { incident ->
            Text(
                text = stringResource(
                    Res.string.profile_devices_mls_fork_incident,
                    incident.conversationId.takeLast(8),
                    incident.epoch,
                    incident.divergentPeerCount,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            // P04-059: the only entry point into ADR 0078 §2 recovery — one button per
            // conversation, always behind the confirmation dialog, never automatic.
            MetoSecondaryButton(
                text = stringResource(Res.string.profile_devices_mls_fork_recover_button),
                onClick = { onAction(DevicesAction.RecoverMlsForkClicked(incident.conversationId)) },
                modifier = Modifier.fillMaxWidth(),
                enabled = !state.isBusy,
                loading = state.isRecoveringMlsFork,
            )
        }
        MetoSecondaryButton(
            text = stringResource(Res.string.profile_devices_security_self_update),
            onClick = { onAction(DevicesAction.RequestImmediateMlsSelfUpdate) },
            modifier = Modifier.fillMaxWidth(),
            enabled = !state.isBusy,
            loading = state.isRequestingMlsSelfUpdate,
        )
        MetoSecondaryButton(
            text = stringResource(Res.string.profile_devices_mls_recovery_button),
            onClick = { onAction(DevicesAction.RecoverRejectedMlsCommitsClicked) },
            modifier = Modifier.fillMaxWidth(),
            enabled = !state.isBusy,
            loading = state.isRecoveringMlsGroups,
        )
        if (state.securityLoadError != null) {
            Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs)) {
                Text(
                    text = stringResource(Res.string.profile_devices_security_load_error),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                MetoSecondaryButton(
                    text = stringResource(Res.string.profile_devices_security_retry),
                    onClick = { onAction(DevicesAction.RefreshClicked) },
                    loading = state.isSecurityLoading,
                )
            }
        } else if (state.isSecurityLoading && state.securityRows.isEmpty()) {
            MetoLoadingIndicator(label = stringResource(Res.string.profile_devices_loading))
        }
        state.securityRows.forEach { row ->
            DeviceSecurityTile(
                row,
                busyDeviceId = state.securityActionDeviceId,
                onRevoke = { device -> onAction(DevicesAction.RevokeDeviceClicked(device)) },
            )
        }
        if (!state.isSecurityLoading && state.securityLoadError == null && state.securityRows.isEmpty()) {
            Text(
                text = stringResource(Res.string.profile_devices_security_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        state.securityNotices.forEach { notice ->
            MetoGlassSurface(modifier = Modifier.fillMaxWidth(), tint = MaterialTheme.colorScheme.error.copy(alpha = 0.08f)) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(MetoSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
                ) {
                    Text(
                        text = stringResource(Res.string.profile_devices_security_notice_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Text(
                        text = stringResource(Res.string.profile_devices_security_other, notice.deviceId),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = stringResource(Res.string.profile_devices_security_key_version, notice.keyVersion),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Text(
                        text = notice.signingKeyFingerprint,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                    if (notice.isAlarm) {
                        Text(
                            text = stringResource(Res.string.profile_devices_security_notice_alarm),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else {
                        Text(
                            text = stringResource(Res.string.profile_devices_security_review_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        MetoSecondaryButton(
                            text = stringResource(Res.string.profile_devices_security_approve),
                            onClick = { onAction(DevicesAction.ApproveSecurityNotice(notice)) },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !state.isSecurityLoading,
                            loading = state.isSecurityLoading,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceSecurityTile(
    row: DeviceSecurityRow,
    busyDeviceId: String?,
    onRevoke: (DeviceSecurityRow) -> Unit,
) {
    MetoGlassSurface(modifier = Modifier.fillMaxWidth(), tint = ProfileSectionColors.Security.copy(alpha = 0.06f)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(MetoSpacing.md),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
        ) {
            Text(
                text = if (row.isCurrentDevice) stringResource(Res.string.profile_devices_security_current)
                else stringResource(Res.string.profile_devices_security_other, row.deviceId),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(text = row.lifecycleLabel.localizedLifecycle(), style = MaterialTheme.typography.labelMedium)
            Text(text = row.assuranceLabelKey.localizedSecurityLabel(), style = MaterialTheme.typography.bodyMedium)
            Text(
                text = stringResource(Res.string.profile_devices_security_key_version, row.keyVersion),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = row.signingKeyFingerprint,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
            Text(
                text = stringResource(if (row.canReceive) Res.string.profile_devices_security_can_receive else Res.string.profile_devices_security_not_recipient),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(if (row.maySendSensitive) Res.string.profile_devices_security_can_send else Res.string.profile_devices_security_cannot_send),
                style = MaterialTheme.typography.bodySmall,
                color = if (row.maySendSensitive) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
            )
            // Only rows the server would accept a revoke for, and never the row this app is running on.
            // The row itself carries the decision (DeviceSecurityRow.canBeRevoked) so that a second list —
            // a preview, an accessibility surface — cannot invent a button the write path would refuse.
            if (row.canBeRevoked) {
                MetoSecondaryButton(
                    text = stringResource(Res.string.profile_devices_security_revoke),
                    onClick = { onRevoke(row) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = busyDeviceId == null,
                    loading = busyDeviceId == row.deviceId,
                )
            }
        }
    }
}

@Composable
private fun String.localizedSecurityLabel(): String = when (this) {
    "security.banner.first_contact" -> stringResource(Res.string.profile_devices_security_first_contact)
    "security.banner.unverified" -> stringResource(Res.string.profile_devices_security_unverified)
    "security.banner.change_unreviewed" -> stringResource(Res.string.profile_devices_security_change)
    "security.banner.rollback_detected" -> stringResource(Res.string.profile_devices_security_rollback)
    "security.banner.verified" -> stringResource(Res.string.profile_devices_security_verified)
    else -> stringResource(Res.string.profile_devices_security_unverified)
}

@Composable
private fun String.localizedLifecycle(): String = when (this) {
    "PendingApproval" -> stringResource(Res.string.profile_devices_security_state_pending)
    "Active" -> stringResource(Res.string.profile_devices_security_state_active)
    "Revoked" -> stringResource(Res.string.profile_devices_security_state_revoked)
    "Replaced" -> stringResource(Res.string.profile_devices_security_state_replaced)
    "LegacyOnly" -> stringResource(Res.string.profile_devices_security_state_legacy)
    else -> this
}

/** A summary of the returned session list, including sessions marked inactive. */
@Composable
private fun DevicesOverview(count: Int) {
    val tint = ProfileSectionColors.Security
    MetoGlassSurface(modifier = Modifier.fillMaxWidth(), tint = tint.copy(alpha = 0.07f)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.md),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
                Box(Modifier.size(MetoSpacing.xxl).background(tint.copy(alpha = 0.15f), CircleShape),
                    contentAlignment = Alignment.Center) {
                    Icon(painterResource(MetoIcons.Devices), contentDescription = null,
                        tint = tint, modifier = Modifier.size(MetoSpacing.lg))
                }
                Text(stringResource(Res.string.profile_devices_overview_title),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(pluralStringResource(Res.plurals.profile_devices_overview_count, count, count),
                style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text(stringResource(Res.string.profile_devices_overview_hint),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * How many other devices there are. A live region, because the list changes under the user when
 * another device signs in or out while this screen is open.
 */
@Composable
private fun OthersCaption(count: Int) {
    Column(
        // Merged, so the announcement carries the count with the caption's words.
        modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    ) {
        MetoSectionCaption(
            title = stringResource(Res.string.profile_devices_other_section),
            // "0 devices" next to "No other devices are signed in." would say it twice.
            badge = if (count == 0) {
                null
            } else {
                pluralStringResource(Res.plurals.profile_devices_count_badge, count, count)
            },
        )
    }
}

/** The failure above a list that is still worth reading: the banner, plus the retry it cannot offer. */
@Composable
private fun DevicesLoadError(state: DevicesUiState, onAction: (DevicesAction) -> Unit) {
    val message = state.loadError.message()
    Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
        MetoErrorBanner(
            message = message,
            onDismiss = { onAction(DevicesAction.LoadErrorDismissed) },
            modifier = Modifier.fillMaxWidth(),
        )
        MetoSecondaryButton(
            text = stringResource(Res.string.profile_devices_retry),
            onClick = { onAction(DevicesAction.RefreshClicked) },
            modifier = Modifier.fillMaxWidth(),
            loading = state.isRefreshing,
        )
    }
}

/**
 * The quiet replacement for a dismissed error banner: the list is still there, it is simply not
 * the current answer, and the retry is one tap away.
 */
@Composable
private fun NotUpToDate(state: DevicesUiState, onAction: (DevicesAction) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(Res.string.profile_devices_not_updated),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(
            onClick = { onAction(DevicesAction.RefreshClicked) },
            enabled = !state.isRefreshing,
            contentPadding = PaddingValues(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xs),
        ) {
            Text(
                text = stringResource(Res.string.profile_devices_retry),
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

/** The words of a failed load, in the language the app is in now. */
@Composable
private fun DevicesLoadError?.message(): String = when (this) {
    DevicesLoadError.Network -> stringResource(Res.string.profile_devices_error_network)
    DevicesLoadError.SessionEnded -> stringResource(Res.string.profile_devices_error_session_ended)
    DevicesLoadError.Unknown, null -> stringResource(Res.string.profile_devices_error_unknown)
}

/**
 * One device: its name, the platform and version it reported, when it was last seen, and — for
 * any device but this one — the Sign out action. The current device carries a badge instead,
 * because signing it out is the Profile tab's Log out button.
 */
@Composable
private fun DeviceTile(
    device: DeviceUi,
    isBusy: Boolean,
    onAction: (DevicesAction) -> Unit,
    isRevoking: Boolean = false,
) {
    val displayName = device.displayName()
    val tint = ProfileSectionColors.Security
    MetoGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        tint = tint.copy(alpha = if (device.isCurrent) 0.08f else 0.035f),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(MetoSpacing.md)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(MetoSpacing.xxxl).background(tint.copy(alpha = 0.14f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(device.platform.iconResource()), contentDescription = null,
                        tint = tint, modifier = Modifier.size(MetoSpacing.xl))
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs)) {
                    Text(displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(device.supportingLine(), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (device.isCurrent) CurrentDeviceBadge()
            }
            if (!device.isCurrent) {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    if (isRevoking) {
                        MetoLoadingIndicator(size = MetoSpacing.xxl, modifier = Modifier.padding(MetoSpacing.sm))
                    } else {
                        SignOutAction(device = device, displayName = displayName, enabled = !isBusy, onAction = onAction)
                    }
                }
            }
        }
    }
}

@Composable
private fun SignOutAction(
    device: DeviceUi,
    displayName: String,
    enabled: Boolean,
    onAction: (DevicesAction) -> Unit,
) {
    // The button is its own semantics node inside the row: it names the device it ends.
    val description = stringResource(Res.string.profile_devices_sign_out_description, displayName)
    TextButton(
        onClick = { onAction(DevicesAction.SignOutClicked(device)) },
        enabled = enabled,
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
        contentPadding = PaddingValues(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xs),
        modifier = Modifier
            // The row may be shorter than a finger; the button inside it never is (R-COMP-24).
            .heightIn(min = MetoSpacing.touchTarget)
            .semantics { contentDescription = description },
    ) {
        Text(
            text = stringResource(Res.string.profile_devices_sign_out),
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

@Composable
private fun CurrentDeviceBadge() {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(ProfileSectionColors.Security.copy(alpha = BADGE_FILL_ALPHA))
            .padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xxs),
    ) {
        Text(
            text = stringResource(Res.string.profile_devices_current_badge),
            style = MaterialTheme.typography.labelSmall,
            color = ProfileSectionColors.readableOnSurface(ProfileSectionColors.Security),
        )
    }
}

/**
 * What the row calls this device. A session that never reported a name (a browser sign-in, or one
 * that predates this feature) gets the neutral label of the app's own language, never an English
 * noun the database picked.
 */
@Composable
private fun DeviceUi.displayName(): String =
    name ?: stringResource(Res.string.profile_devices_name_unknown)

/** "Android 16 · MetoChat 1.4.0 · Active 2 hours ago", in the language the device is in now. */
@Composable
private fun DeviceUi.supportingLine(): String {
    val platform = stringResource(platform.labelResource())
    val version = osVersion?.takeIf { it.isNotBlank() }
    val os = if (version != null) "$platform $version" else platform
    val app = appVersion?.takeIf { it.isNotBlank() }
    val platformLine = if (app != null) "$os · ${stringResource(Res.string.profile_devices_app_version, app)}" else os
    return "$platformLine · ${if (isStale) stringResource(Res.string.profile_devices_inactive) else activity.line()}"
}

@Composable
private fun DeviceActivityUi.line(): String = when (this) {
    DeviceActivityUi.Now -> stringResource(Res.string.profile_devices_activity_now)
    is DeviceActivityUi.Minutes -> pluralStringResource(Res.plurals.profile_devices_activity_minutes, value, value)
    is DeviceActivityUi.Hours -> pluralStringResource(Res.plurals.profile_devices_activity_hours, value, value)
    DeviceActivityUi.Yesterday -> stringResource(Res.string.profile_devices_activity_yesterday)
    is DeviceActivityUi.Days -> pluralStringResource(Res.plurals.profile_devices_activity_days, value, value)
    is DeviceActivityUi.Weeks -> pluralStringResource(Res.plurals.profile_devices_activity_weeks, value, value)
}

private fun DevicePlatform.iconResource(): DrawableResource = when (this) {
    DevicePlatform.ANDROID -> MetoIcons.PhoneAndroid
    DevicePlatform.IOS -> MetoIcons.PhoneIphone
    DevicePlatform.DESKTOP -> MetoIcons.Laptop
    DevicePlatform.UNKNOWN -> MetoIcons.Devices
}

private fun DevicePlatform.labelResource(): StringResource = when (this) {
    DevicePlatform.ANDROID -> Res.string.profile_devices_platform_android
    DevicePlatform.IOS -> Res.string.profile_devices_platform_ios
    DevicePlatform.DESKTOP -> Res.string.profile_devices_platform_desktop
    DevicePlatform.UNKNOWN -> Res.string.profile_devices_platform_unknown
}

@Composable
private fun DevicesConfirmation(state: DevicesUiState, onAction: (DevicesAction) -> Unit) {
    when (val confirmation = state.confirmation) {
        null -> Unit
        is DeviceRevocationConfirmation.One -> {
            val device = confirmation.device
            MetoAlertDialog(
                onDismissRequest = { onAction(DevicesAction.ConfirmationDismissed) },
                title = stringResource(
                    Res.string.profile_devices_confirm_one_title,
                    device.displayName(),
                ),
                body = stringResource(Res.string.profile_devices_confirm_one_body),
                icon = MetoIcons.Logout,
                tint = MaterialTheme.colorScheme.error,
                confirm = MetoDialogAction(
                    text = stringResource(Res.string.profile_devices_confirm_action),
                    onClick = { onAction(DevicesAction.ConfirmationAccepted) },
                    isDestructive = true,
                ),
                dismiss = MetoDialogAction(
                    text = stringResource(Res.string.profile_action_cancel),
                    onClick = { onAction(DevicesAction.ConfirmationDismissed) },
                ),
            )
        }
        is DeviceRevocationConfirmation.KeyPackage -> MetoAlertDialog(
            onDismissRequest = { onAction(DevicesAction.ConfirmationDismissed) },
            title = stringResource(Res.string.profile_devices_security_revoke_title, confirmation.row.shortId),
            // This body is the whole point of P03-098's third clause: it says what the write does, and it
            // says in the same breath what it does not do. tools/verify-mls-revoke-claims.py fails the build if
            // either half is edited away, because an optimistic copy here is the bug the box was opened for.
            body = stringResource(Res.string.profile_devices_security_revoke_body),
            icon = MetoIcons.Block,
            tint = MaterialTheme.colorScheme.error,
            confirm = MetoDialogAction(
                text = stringResource(Res.string.profile_devices_security_revoke_confirm),
                onClick = { onAction(DevicesAction.ConfirmationAccepted) },
                isDestructive = true,
            ),
            dismiss = MetoDialogAction(
                text = stringResource(Res.string.profile_action_cancel),
                onClick = { onAction(DevicesAction.ConfirmationDismissed) },
            ),
        )
        DeviceRevocationConfirmation.MlsCommitRecovery -> MetoAlertDialog(
            onDismissRequest = { onAction(DevicesAction.ConfirmationDismissed) },
            title = stringResource(Res.string.profile_devices_mls_recovery_title),
            body = stringResource(Res.string.profile_devices_mls_recovery_body),
            tint = MaterialTheme.colorScheme.primary,
            confirm = MetoDialogAction(
                text = stringResource(Res.string.profile_devices_mls_recovery_confirm),
                onClick = { onAction(DevicesAction.ConfirmationAccepted) },
            ),
            dismiss = MetoDialogAction(
                text = stringResource(Res.string.profile_action_cancel),
                onClick = { onAction(DevicesAction.ConfirmationDismissed) },
            ),
        )
        is DeviceRevocationConfirmation.MlsForkRecovery -> MetoAlertDialog(
            onDismissRequest = { onAction(DevicesAction.ConfirmationDismissed) },
            title = stringResource(Res.string.profile_devices_mls_fork_recovery_title),
            body = stringResource(Res.string.profile_devices_mls_fork_recovery_body),
            tint = MaterialTheme.colorScheme.primary,
            confirm = MetoDialogAction(
                text = stringResource(Res.string.profile_devices_mls_fork_recovery_confirm),
                onClick = { onAction(DevicesAction.ConfirmationAccepted) },
            ),
            dismiss = MetoDialogAction(
                text = stringResource(Res.string.profile_action_cancel),
                onClick = { onAction(DevicesAction.ConfirmationDismissed) },
            ),
        )
        is DeviceRevocationConfirmation.Others -> MetoAlertDialog(
            onDismissRequest = { onAction(DevicesAction.ConfirmationDismissed) },
            title = pluralStringResource(
                Res.plurals.profile_devices_confirm_others_title,
                confirmation.count,
                confirmation.count,
            ),
            body = stringResource(Res.string.profile_devices_confirm_others_body),
            icon = MetoIcons.Logout,
            tint = MaterialTheme.colorScheme.error,
            confirm = MetoDialogAction(
                text = stringResource(Res.string.profile_devices_confirm_action),
                onClick = { onAction(DevicesAction.ConfirmationAccepted) },
                isDestructive = true,
            ),
            dismiss = MetoDialogAction(
                text = stringResource(Res.string.profile_action_cancel),
                onClick = { onAction(DevicesAction.ConfirmationDismissed) },
            ),
        )
    }
}
