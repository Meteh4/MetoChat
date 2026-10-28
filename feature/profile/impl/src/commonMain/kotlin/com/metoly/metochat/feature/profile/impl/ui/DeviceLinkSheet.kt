@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.component.MetoLoadingIndicator
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.rememberMetoModalBottomSheetState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.core.ui.qrcode.MetoQrCode
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_link_authorizing
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_link_confirm_body
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_link_confirm_button
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_link_confirm_title
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_link_device_title
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_link_expires
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_link_expired
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_link_failed
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_link_invalid_code
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_link_qr_instructions
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_link_scan_button
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_link_scan_cancel
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_link_scan_prompt
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_link_scan_subtitle
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_link_scan_title
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_link_scanner_unavailable
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_link_permission_denied
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_link_preparing
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_link_security_warning
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_link_target_key_warning
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_link_waiting
import com.metoly.metochat.feature.profile.impl.ui.devices.DeviceLinkAction
import com.metoly.metochat.feature.profile.impl.ui.devices.DeviceLinkCompletion
import com.metoly.metochat.feature.profile.impl.ui.devices.DeviceLinkEffect
import com.metoly.metochat.feature.profile.impl.ui.devices.DeviceLinkFailure
import com.metoly.metochat.feature.profile.impl.ui.devices.DeviceLinkPhase
import com.metoly.metochat.feature.profile.impl.ui.devices.DeviceLinkViewModel
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

/** QR pairing sheet; Desktop shows the request and an already signed-in phone scans it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DeviceLinkSheet(
    onLinked: (DeviceLinkCompletion) -> Unit,
    onDismiss: () -> Unit,
    viewModel: DeviceLinkViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scannerTitle = stringResource(Res.string.profile_e2ee_link_scan_title)
    val scannerSubtitle = stringResource(Res.string.profile_e2ee_link_scan_subtitle)
    val scannerCancel = stringResource(Res.string.profile_e2ee_link_scan_cancel)
    val accentArgb = MaterialTheme.colorScheme.primary.toArgb().toLong()

    LaunchedEffect(viewModel) { viewModel.onAction(DeviceLinkAction.Opened) }
    ObserveAsEvents(viewModel.effects) { effect ->
        when (effect) {
            DeviceLinkEffect.TargetLinked -> onLinked(DeviceLinkCompletion.Target)
            DeviceLinkEffect.SourceAuthorized -> onLinked(DeviceLinkCompletion.Source)
        }
    }
    DisposableEffect(viewModel) {
        onDispose { viewModel.onAction(DeviceLinkAction.Dismissed) }
    }

    MetoGlassModalBottomSheet(
        onDismissRequest = {
            viewModel.onAction(DeviceLinkAction.Dismissed)
            onDismiss()
        },
        sheetState = rememberMetoModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = MetoSpacing.formMaxWidth)
                .fillMaxWidth()
                .fillMaxHeight(DEVICE_LINK_SHEET_HEIGHT)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MetoSpacing.lg)
                .padding(bottom = MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.md),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            KeySheetHeader(
                icon = MetoIcons.Devices,
                title = stringResource(Res.string.profile_e2ee_link_device_title),
                subtitle = when (state.phase) {
                    DeviceLinkPhase.AwaitingConfirmation ->
                        stringResource(Res.string.profile_e2ee_link_confirm_title)
                    DeviceLinkPhase.WaitingForApproval ->
                        stringResource(Res.string.profile_e2ee_link_qr_instructions)
                    else -> stringResource(Res.string.profile_e2ee_link_scan_prompt)
                },
            )
            KeySheetNotice(
                text = stringResource(Res.string.profile_e2ee_link_security_warning),
                icon = MetoIcons.Lock,
            )
            if (!state.canScan) {
                KeySheetNotice(text = stringResource(Res.string.profile_e2ee_link_target_key_warning))
            }
            if (state.phase == DeviceLinkPhase.AwaitingConfirmation) {
                Text(
                    text = stringResource(Res.string.profile_e2ee_link_confirm_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }

            val size = state.qrSize
            val darkModules = state.qrDarkModules
            if (size != null && darkModules != null) {
                MetoQrCode(
                    matrixSize = size,
                    darkModules = darkModules,
                    contentDescription = stringResource(Res.string.profile_e2ee_link_qr_instructions),
                    modifier = Modifier.size(MetoSpacing.qrCodeSize),
                )
                Text(
                    text = stringResource(Res.string.profile_e2ee_link_expires),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }

            when (state.phase) {
                DeviceLinkPhase.CreatingRequest -> ProgressMessage(
                    text = stringResource(Res.string.profile_e2ee_link_preparing),
                )
                DeviceLinkPhase.Authorizing -> ProgressMessage(
                    text = stringResource(Res.string.profile_e2ee_link_authorizing),
                )
                DeviceLinkPhase.WaitingForApproval -> ProgressMessage(
                    text = stringResource(Res.string.profile_e2ee_link_waiting),
                )
                else -> Unit
            }

            state.failure?.let { failure ->
                Text(
                    text = stringResource(
                        when (failure) {
                            DeviceLinkFailure.InvalidCode -> Res.string.profile_e2ee_link_invalid_code
                            DeviceLinkFailure.Expired -> Res.string.profile_e2ee_link_expired
                            DeviceLinkFailure.TransferFailed -> Res.string.profile_e2ee_link_failed
                            DeviceLinkFailure.ScannerUnavailable -> Res.string.profile_e2ee_link_scanner_unavailable
                            DeviceLinkFailure.PermissionDenied -> Res.string.profile_e2ee_link_permission_denied
                        },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            }

            if (state.phase == DeviceLinkPhase.AwaitingConfirmation) {
                MetoPrimaryButton(
                    text = stringResource(Res.string.profile_e2ee_link_confirm_button),
                    onClick = { viewModel.onAction(DeviceLinkAction.ConfirmShareClicked) },
                )
            }
            if (state.canScan && state.phase in setOf(DeviceLinkPhase.ScanPrompt, DeviceLinkPhase.Failed)) {
                MetoPrimaryButton(
                    text = stringResource(Res.string.profile_e2ee_link_scan_button),
                    onClick = {
                        viewModel.onAction(
                            DeviceLinkAction.ScanClicked(
                                accentArgb = accentArgb,
                                title = scannerTitle,
                                subtitle = scannerSubtitle,
                                cancelLabel = scannerCancel,
                            ),
                        )
                    },
                )
            }

            if (!state.canScan && state.phase == DeviceLinkPhase.Failed) {
                MetoPrimaryButton(
                    text = stringResource(Res.string.profile_e2ee_link_scan_button),
                    onClick = { viewModel.onAction(DeviceLinkAction.RetryClicked) },
                )
            }
            Spacer(Modifier.height(MetoSpacing.xs))
        }
    }
}

@Composable
private fun ProgressMessage(text: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MetoLoadingIndicator(modifier = Modifier.size(24.dp), size = 24.dp)
        Text(
            text = text,
            modifier = Modifier.padding(start = MetoSpacing.sm),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private val DEVICE_LINK_SHEET_HEIGHT = 0.9f
