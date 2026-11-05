@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.component.MetoIconDisc
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoRadioButton
import com.metoly.metochat.core.designsystem.component.MetoRadioButtonDefaults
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
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_details_collapsed
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_details_expanded
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_hero_subtitle
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_included_summary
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
        DataExportHero()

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

        val nextAllowedAt = latestJob?.nextAllowedRequestAt
        val isRateLimited = nextAllowedAt != null && nextAllowedAt > now && latestJob.status != DataExportStatus.FAILED
        val hasActiveJob = latestJob?.isActive == true
        val optionsEnabled = !sheet.isRequesting && !sheet.isDownloading && !sheet.isRefreshing && !hasActiveJob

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
                tint = ProfileSectionColors.Account,
                titleColor = if (inAppSelected) ProfileSectionColors.readableOnSurface(ProfileSectionColors.Account)
                    else MaterialTheme.colorScheme.onSurface,
                supportingText = stringResource(Res.string.profile_data_export_delivery_in_app_subtitle),
                enabled = optionsEnabled,
                selected = inAppSelected,
                selectedColor = ProfileSectionColors.Account,
                role = Role.RadioButton,
                onClick = { onAction(ProfileAction.SelectDataExportDeliveryMethod(DataExportDeliveryMethod.IN_APP)) },
                trailing = {
                    MetoRadioButton(
                        selected = inAppSelected,
                        onClick = null,
                        colors = MetoRadioButtonDefaults.colors(
                            selectedColor = ProfileSectionColors.Account,
                            dotColor = ProfileSectionColors.onAccent(ProfileSectionColors.Account),
                        ),
                    )
                },
            )
            val emailSelected = sheet.deliveryMethod == DataExportDeliveryMethod.EMAIL
            MetoSettingTile(
                title = stringResource(Res.string.profile_data_export_delivery_email_title),
                icon = MetoIcons.Mail,
                tint = ProfileSectionColors.Account,
                titleColor = if (emailSelected) ProfileSectionColors.readableOnSurface(ProfileSectionColors.Account)
                    else MaterialTheme.colorScheme.onSurface,
                supportingText = stringResource(Res.string.profile_data_export_delivery_email_subtitle),
                enabled = optionsEnabled,
                selected = emailSelected,
                selectedColor = ProfileSectionColors.Account,
                role = Role.RadioButton,
                onClick = { onAction(ProfileAction.SelectDataExportDeliveryMethod(DataExportDeliveryMethod.EMAIL)) },
                trailing = {
                    MetoRadioButton(
                        selected = emailSelected,
                        onClick = null,
                        colors = MetoRadioButtonDefaults.colors(
                            selectedColor = ProfileSectionColors.Account,
                            dotColor = ProfileSectionColors.onAccent(ProfileSectionColors.Account),
                        ),
                    )
                },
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
            enabled = !sheet.isRequesting && !sheet.isDownloading && !sheet.isRefreshing && !hasActiveJob && !isRateLimited,
            loading = sheet.isRequesting,
        )
        DataExportIncludedSection()
        Spacer(Modifier.height(MetoSpacing.lg))
    }
}

/** A short orientation followed by the archive and expiry details, kept together as one card. */
@Composable
private fun DataExportHero() {
    Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.md)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
        ) {
            MetoIconDisc(icon = MetoIcons.Download, tint = ProfileSectionColors.Account, size = MetoSpacing.floatingActionButtonSize)
            ProfileSheetHeader(
                title = stringResource(Res.string.profile_data_export_title),
                subtitle = stringResource(Res.string.profile_data_export_hero_subtitle),
                modifier = Modifier.weight(1f),
            )
        }
        MetoGlassSurface(
            modifier = Modifier.fillMaxWidth(),
            tint = ProfileSectionColors.Account.copy(alpha = 0.07f),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(MetoSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(MetoSpacing.md),
            ) {
                Text(
                    text = stringResource(Res.string.profile_data_export_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
                ) {
                    Icon(
                        painter = painterResource(MetoIcons.Schedule),
                        contentDescription = null,
                        tint = ProfileSectionColors.Account,
                        modifier = Modifier.size(MetoSpacing.lg),
                    )
                    Text(
                        text = stringResource(Res.string.profile_data_export_privacy_caption),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** The four full scope descriptions remain available without pushing the primary action away. */
@Composable
private fun DataExportIncludedSection() {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val expandedLabel = stringResource(
        if (expanded) Res.string.profile_data_export_details_expanded else Res.string.profile_data_export_details_collapsed,
    )
    Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
        MetoSettingTile(
            title = stringResource(Res.string.profile_data_export_included_section),
            supportingText = stringResource(Res.string.profile_data_export_included_summary),
            icon = MetoIcons.Description,
            tint = ProfileSectionColors.Account,
            onClick = { expanded = !expanded },
            modifier = Modifier.semantics { stateDescription = expandedLabel },
            trailing = {
                Icon(
                    painter = painterResource(MetoIcons.KeyboardArrowDown),
                    contentDescription = null,
                    modifier = Modifier.size(MetoSpacing.xl).graphicsLayer { rotationZ = if (expanded) 180f else 0f },
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
        )
        AnimatedVisibility(visible = expanded) {
            DataExportGlassCard {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(MetoSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(MetoSpacing.md),
                ) {
                    IncludedDataRow(MetoIcons.Person, stringResource(Res.string.profile_data_export_included_profile))
                    IncludedDataRow(MetoIcons.Groups, stringResource(Res.string.profile_data_export_included_social))
                    IncludedDataRow(MetoIcons.ChatBubble, stringResource(Res.string.profile_data_export_included_messages))
                    IncludedDataRow(MetoIcons.Description, stringResource(Res.string.profile_data_export_included_media))
                }
            }
        }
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
                modifier = Modifier.fillMaxWidth().padding(MetoSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(MetoSpacing.md),
            ) {
                Row(
                    modifier = Modifier.semantics(mergeDescendants = true) {
                        liveRegion = LiveRegionMode.Polite
                    },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
                ) {
                    when (effectiveStatus) {
                        DataExportStatus.PENDING, DataExportStatus.PROCESSING -> Box(
                            modifier = Modifier.size(MetoSpacing.touchTarget),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(MetoSpacing.xl),
                                strokeWidth = 2.5.dp,
                                color = ProfileSectionColors.Account,
                            )
                        }
                        DataExportStatus.READY -> MetoIconDisc(
                            icon = MetoIcons.CheckCircle,
                            tint = MetoSettingColors.Members,
                            size = MetoSpacing.touchTarget,
                        )
                        DataExportStatus.EXPIRED -> MetoIconDisc(
                            icon = MetoIcons.Schedule,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            size = MetoSpacing.touchTarget,
                        )
                        DataExportStatus.FAILED -> MetoIconDisc(
                            icon = MetoIcons.Error,
                            tint = MaterialTheme.colorScheme.error,
                            size = MetoSpacing.touchTarget,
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
                            color = ProfileSectionColors.Account,
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = ProfileSectionColors.Account)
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
    MetoGlassSurface(
        modifier = Modifier.fillMaxWidth().border(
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
            tint = ProfileSectionColors.Account,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
