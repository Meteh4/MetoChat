@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.component.MetoIconDisc
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoRadioButton
import com.metoly.metochat.core.designsystem.component.MetoSecondaryButton
import com.metoly.metochat.core.designsystem.component.MetoSectionCaption
import com.metoly.metochat.core.designsystem.component.MetoSettingTile
import com.metoly.metochat.core.designsystem.component.rememberMetoModalBottomSheetState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoBorder
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.user.DataExportDeliveryMethod
import com.metoly.metochat.core.model.user.DataExportJob
import com.metoly.metochat.core.model.user.DataExportStatus
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.core.ui.time.MetoDateTimeFormatter
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_delivery_email_subtitle
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_delivery_email_title
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_delivery_in_app_subtitle
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_delivery_in_app_title
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_delivery_section
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_description
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_download_action
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_downloading_action
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_expires_at
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_included_media
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_included_messages
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_included_profile
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_included_section
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_included_social
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_privacy_caption
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_rate_limit_until
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_refresh_action
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_request_action
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_requested_at
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_requesting_action
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_status_expired
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_status_failed
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_status_pending
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_status_processing
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_status_ready
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_status_ready_email_sent
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_status_section
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_title
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * Glass bottom sheet for requesting, inspecting, and downloading a DSAR personal data export
 * archive (`ADR 0037`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfileDataExportSheet(
    sheet: ProfileSheet.DataExport,
    latestJob: DataExportJob?,
    onAction: (ProfileAction) -> Unit,
) {
    val isBusyState = rememberUpdatedState(sheet.isRequesting || sheet.isDownloading)
    val sheetState = rememberMetoModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target -> !isBusyState.value || target != SheetValue.Hidden },
    )
    MetoGlassModalBottomSheet(
        onDismissRequest = { if (!isBusyState.value) onAction(ProfileAction.SheetDismissed) },
        sheetState = sheetState,
    ) {
        ProfileDataExportSheetContent(
            sheet = sheet,
            latestJob = latestJob,
            onAction = onAction,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = MetoSpacing.formMaxWidth)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MetoSpacing.lg),
        )
    }
}

@Composable
internal fun ProfileDataExportSheetContent(
    sheet: ProfileSheet.DataExport,
    latestJob: DataExportJob?,
    onAction: (ProfileAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentOnAction by rememberUpdatedState(onAction)
    var now by remember { mutableStateOf(Clock.System.now()) }

    LaunchedEffect(latestJob?.id, latestJob?.status, latestJob?.expiresAt, latestJob?.nextAllowedRequestAt) {
        val currentNow = Clock.System.now()
        now = currentNow
        val nextBoundary = listOfNotNull(
            latestJob?.expiresAt?.takeIf { latestJob.status == DataExportStatus.READY && it > currentNow },
            latestJob?.nextAllowedRequestAt?.takeIf { it > currentNow },
        ).minOrNull() ?: return@LaunchedEffect

        val waitDuration = nextBoundary - currentNow
        if (waitDuration.isPositive()) {
            delay(waitDuration)
        }
        now = Clock.System.now()
        currentOnAction(ProfileAction.RefreshDataExportStatus)
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.md),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
        ) {
            MetoIconDisc(
                icon = MetoIcons.Download,
                tint = MetoSettingColors.DataExport,
            )
            ProfileSheetHeader(
                title = stringResource(Res.string.profile_data_export_title),
                subtitle = stringResource(Res.string.profile_data_export_privacy_caption),
                modifier = Modifier.weight(1f),
            )
        }

        Text(
            text = stringResource(Res.string.profile_data_export_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (latestJob != null) {
            DataExportJobStatusCard(
                job = latestJob,
                now = now,
                isDownloading = sheet.isDownloading,
                downloadProgress = sheet.downloadProgress,
                isRefreshing = sheet.isRefreshing,
                onDownload = { onAction(ProfileAction.DownloadDataExport) },
                onRefresh = { onAction(ProfileAction.RefreshDataExportStatus) },
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs)) {
            MetoSectionCaption(title = stringResource(Res.string.profile_data_export_included_section))
            DataExportGlassCard {
                Column(
                    modifier = Modifier.padding(MetoSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
                ) {
                    IncludedDataRow(
                        icon = MetoIcons.Person,
                        text = stringResource(Res.string.profile_data_export_included_profile),
                    )
                    IncludedDataRow(
                        icon = MetoIcons.Groups,
                        text = stringResource(Res.string.profile_data_export_included_social),
                    )
                    IncludedDataRow(
                        icon = MetoIcons.ChatBubble,
                        text = stringResource(Res.string.profile_data_export_included_messages),
                    )
                    IncludedDataRow(
                        icon = MetoIcons.Description,
                        text = stringResource(Res.string.profile_data_export_included_media),
                    )
                }
            }
        }

        val nextAllowedAt = latestJob?.nextAllowedRequestAt
        val isRateLimited = nextAllowedAt != null && nextAllowedAt > now && latestJob.status != DataExportStatus.FAILED
        val hasActiveJob = latestJob?.isActive == true
        val optionsEnabled = !sheet.isRequesting && !hasActiveJob

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
        ) {
            MetoSectionCaption(title = stringResource(Res.string.profile_data_export_delivery_section))
            val inAppSelected = sheet.deliveryMethod == DataExportDeliveryMethod.IN_APP
            MetoSettingTile(
                title = stringResource(Res.string.profile_data_export_delivery_in_app_title),
                icon = MetoIcons.Download,
                tint = MetoSettingColors.DataExport,
                supportingText = stringResource(Res.string.profile_data_export_delivery_in_app_subtitle),
                enabled = optionsEnabled,
                selected = inAppSelected,
                role = Role.RadioButton,
                onClick = { onAction(ProfileAction.SelectDataExportDeliveryMethod(DataExportDeliveryMethod.IN_APP)) },
                trailing = { MetoRadioButton(selected = inAppSelected, onClick = null) },
            )
            val emailSelected = sheet.deliveryMethod == DataExportDeliveryMethod.EMAIL
            MetoSettingTile(
                title = stringResource(Res.string.profile_data_export_delivery_email_title),
                icon = MetoIcons.Mail,
                tint = MetoSettingColors.DataExport,
                supportingText = stringResource(Res.string.profile_data_export_delivery_email_subtitle),
                enabled = optionsEnabled,
                selected = emailSelected,
                role = Role.RadioButton,
                onClick = { onAction(ProfileAction.SelectDataExportDeliveryMethod(DataExportDeliveryMethod.EMAIL)) },
                trailing = { MetoRadioButton(selected = emailSelected, onClick = null) },
            )
        }

        if (isRateLimited && !hasActiveJob) {
            Text(
                text = stringResource(
                    Res.string.profile_data_export_rate_limit_until,
                    MetoDateTimeFormatter.dateTime(nextAllowedAt),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = MetoSpacing.xs),
            )
        }

        MetoPrimaryButton(
            text = stringResource(
                if (sheet.isRequesting) {
                    Res.string.profile_data_export_requesting_action
                } else {
                    Res.string.profile_data_export_request_action
                },
            ),
            onClick = { onAction(ProfileAction.SubmitDataExportRequest) },
            enabled = !sheet.isRequesting && !hasActiveJob && !isRateLimited,
            loading = sheet.isRequesting,
        )
        Spacer(Modifier.height(MetoSpacing.lg))
    }
}

@Composable
private fun DataExportJobStatusCard(
    job: DataExportJob,
    now: Instant,
    isDownloading: Boolean,
    downloadProgress: Float?,
    isRefreshing: Boolean,
    onDownload: () -> Unit,
    onRefresh: () -> Unit,
) {
    val effectiveStatus = if (job.status == DataExportStatus.READY && job.isExpiredAt(now)) {
        DataExportStatus.EXPIRED
    } else {
        job.status
    }
    val canDownloadNow = job.canDownloadAt(now)

    Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs)) {
        MetoSectionCaption(title = stringResource(Res.string.profile_data_export_status_section))
        DataExportGlassCard {
            Column(
                modifier = Modifier.padding(MetoSpacing.md),
                verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            ) {
                Row(
                    modifier = Modifier.semantics(mergeDescendants = true) {
                        liveRegion = LiveRegionMode.Polite
                    },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
                ) {
                    when (effectiveStatus) {
                        DataExportStatus.PENDING,
                        DataExportStatus.PROCESSING,
                        -> CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.5.dp,
                            color = MetoSettingColors.DataExport,
                        )
                        DataExportStatus.READY -> Icon(
                            painter = painterResource(MetoIcons.CheckCircle),
                            contentDescription = null,
                            tint = MetoSettingColors.Members,
                            modifier = Modifier.size(20.dp),
                        )
                        DataExportStatus.EXPIRED -> Icon(
                            painter = painterResource(MetoIcons.Schedule),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                        DataExportStatus.FAILED -> Icon(
                            painter = painterResource(MetoIcons.Error),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Text(
                        text = when (effectiveStatus) {
                            DataExportStatus.PENDING -> stringResource(Res.string.profile_data_export_status_pending)
                            DataExportStatus.PROCESSING -> stringResource(Res.string.profile_data_export_status_processing)
                            DataExportStatus.READY -> if (job.emailSentAt != null) {
                                stringResource(Res.string.profile_data_export_status_ready_email_sent)
                            } else {
                                stringResource(Res.string.profile_data_export_status_ready)
                            }
                            DataExportStatus.EXPIRED -> stringResource(Res.string.profile_data_export_status_expired)
                            DataExportStatus.FAILED -> stringResource(Res.string.profile_data_export_status_failed)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }

                val metaParts = buildList {
                    job.fileName?.takeIf { it.isNotBlank() }?.let { add(it) }
                    job.sizeBytes?.takeIf { it > 0L }?.let { add(MediaFormatter.fileSize(it)) }
                }
                if (metaParts.isNotEmpty()) {
                    Text(
                        text = metaParts.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Text(
                    text = stringResource(
                        Res.string.profile_data_export_requested_at,
                        MetoDateTimeFormatter.dateTime(job.requestedAt),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                val expiresAt = job.expiresAt
                if (effectiveStatus == DataExportStatus.READY && expiresAt != null) {
                    Text(
                        text = stringResource(
                            Res.string.profile_data_export_expires_at,
                            MetoDateTimeFormatter.dateTime(expiresAt),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                AnimatedVisibility(visible = isDownloading) {
                    if (downloadProgress != null) {
                        LinearProgressIndicator(
                            progress = { downloadProgress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }

                if (canDownloadNow) {
                    MetoPrimaryButton(
                        text = stringResource(
                            if (isDownloading) {
                                Res.string.profile_data_export_downloading_action
                            } else {
                                Res.string.profile_data_export_download_action
                            },
                        ),
                        onClick = onDownload,
                        enabled = !isDownloading,
                        loading = isDownloading,
                        icon = { Icon(painter = painterResource(MetoIcons.Download), contentDescription = null) },
                    )
                } else if (job.isActive) {
                    MetoSecondaryButton(
                        text = stringResource(Res.string.profile_data_export_refresh_action),
                        onClick = onRefresh,
                        enabled = !isRefreshing,
                        loading = isRefreshing,
                    )
                }
            }
        }
    }
}

@Composable
private fun DataExportGlassCard(
    content: @Composable () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = MetoBorder.width,
                color = MetoBorder.color,
                shape = MaterialTheme.shapes.large,
            ),
        content = content,
    )
}

@Composable
private fun IncludedDataRow(
    icon: DrawableResource,
    text: String,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = MetoSettingColors.DataExport,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
