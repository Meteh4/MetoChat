@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.metoly.metochat.core.designsystem.component.MetoAlertDialog
import com.metoly.metochat.core.designsystem.component.MetoDialogAction
import com.metoly.metochat.core.designsystem.component.MetoDisclosureRow
import com.metoly.metochat.core.domain.message.repository.BackupState
import com.metoly.metochat.core.designsystem.component.MetoEditableAvatar
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.component.MetoLabeledIconButton
import com.metoly.metochat.core.designsystem.component.MetoSectionCaption
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.avatar.MetoAvatar
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.profile_action_cancel
import com.metoly.metochat.feature.profile.impl.resources.profile_action_delete_account
import com.metoly.metochat.feature.profile.impl.resources.profile_action_sign_out
import com.metoly.metochat.feature.profile.impl.resources.profile_action_sign_out_anyway
import com.metoly.metochat.feature.profile.impl.resources.profile_avatar_edit
import com.metoly.metochat.feature.profile.impl.resources.profile_avatar_open
import com.metoly.metochat.feature.profile.impl.resources.profile_blocked_row_description
import com.metoly.metochat.feature.profile.impl.resources.profile_blocked_row_title
import com.metoly.metochat.feature.profile.impl.resources.profile_delete_account_confirm_body
import com.metoly.metochat.feature.profile.impl.resources.profile_delete_account_confirm_send_code
import com.metoly.metochat.feature.profile.impl.resources.profile_delete_account_confirm_title
import com.metoly.metochat.feature.profile.impl.resources.profile_delete_account_row_subtitle
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_row_description
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_row_only_this
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_row_others
import com.metoly.metochat.feature.profile.impl.resources.profile_devices_title
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_backup_subtitle
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_backup_state_backed_up
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_backup_state_missing
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_delete_backup_title
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_backup_title
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_link_device_subtitle
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_link_device_title
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_restore_subtitle
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_restore_title
import com.metoly.metochat.feature.profile.impl.resources.profile_export_data
import com.metoly.metochat.feature.profile.impl.resources.profile_export_data_subtitle
import com.metoly.metochat.feature.profile.impl.resources.profile_export_data_subtitle_processing
import com.metoly.metochat.feature.profile.impl.resources.profile_export_data_subtitle_ready
import com.metoly.metochat.feature.profile.impl.resources.profile_group_account
import com.metoly.metochat.feature.profile.impl.resources.profile_group_app
import com.metoly.metochat.feature.profile.impl.resources.profile_group_security
import com.metoly.metochat.feature.profile.impl.resources.profile_notifications_title
import com.metoly.metochat.feature.profile.impl.resources.profile_presence_privacy_title
import com.metoly.metochat.feature.profile.impl.resources.profile_section_bio
import com.metoly.metochat.feature.profile.impl.resources.profile_section_bio_empty
import com.metoly.metochat.feature.profile.impl.resources.profile_section_details
import com.metoly.metochat.feature.profile.impl.resources.profile_section_details_description
import com.metoly.metochat.feature.profile.impl.resources.profile_section_notifications_description
import com.metoly.metochat.feature.profile.impl.resources.profile_shortcut_bio
import com.metoly.metochat.feature.profile.impl.resources.profile_shortcut_edit
import com.metoly.metochat.feature.profile.impl.resources.profile_shortcut_notifications
import com.metoly.metochat.feature.profile.impl.resources.profile_sign_out_body
import com.metoly.metochat.feature.profile.impl.resources.profile_sign_out_title
import com.metoly.metochat.feature.profile.impl.resources.profile_sign_out_sticker_warning
import com.metoly.metochat.feature.profile.impl.resources.profile_storage_row
import com.metoly.metochat.feature.profile.impl.resources.profile_storage_row_description
import com.metoly.metochat.feature.profile.impl.resources.profile_theme_title
import com.metoly.metochat.feature.profile.impl.resources.retention_row_subtitle
import com.metoly.metochat.feature.profile.impl.resources.retention_row_title
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock

/**
 * Who is signed in: the photo opens full screen, while its separate pencil edits it (R-COMP-46).
 * The handle, name and registered e-mail follow; the bio is in its row below.
 */
@Composable
internal fun ProfileHeader(
    state: ProfileUiState,
    onAction: (ProfileAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = MetoSettingColors.Profile
    val fullName = state.fullName?.takeIf { it.isNotBlank() }
    val nickname = state.nickname?.takeIf { it.isNotBlank() }
    val canEdit = !state.isSigningOut && !state.isDeletingAccount
    val canViewPhoto = canEdit && !state.avatarUrl.isNullOrBlank()
    val viewPhotoLabel = stringResource(Res.string.profile_avatar_open)
    MetoGlassSurface(modifier = modifier.fillMaxWidth(), tint = accent.copy(alpha = 0.035f)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
        ) {
            MetoEditableAvatar(
                onEditClick = { onAction(ProfileAction.EditPhotoClicked) },
                editContentDescription = stringResource(Res.string.profile_avatar_edit),
                enabled = canEdit,
                isBusy = state.isAvatarUpdating,
            ) { size ->
                MetoAvatar(
                    imageUrl = state.avatarUrl,
                    contentDescription = null,
                    size = size,
                    userId = state.userId,
                    modifier = if (canViewPhoto) Modifier.clip(CircleShape).clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClickLabel = viewPhotoLabel,
                        role = Role.Button,
                        onClick = { onAction(ProfileAction.OpenPhotoPreviewClicked) },
                    ) else Modifier,
                )
            }
            Spacer(Modifier.height(MetoSpacing.sm))
            (fullName ?: nickname)?.let { name ->
                Text(
                    text = name,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (fullName != null && nickname != null) {
                Text(
                    text = nickname,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            state.email?.takeIf { it.isNotBlank() }?.let { email ->
                Text(
                    text = email,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(MetoSpacing.md))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
                verticalAlignment = Alignment.Top,
            ) {
                MetoLabeledIconButton(
                    icon = MetoIcons.Badge,
                    label = stringResource(Res.string.profile_shortcut_edit),
                    tint = accent,
                    onClick = { onAction(ProfileAction.OpenDetailsClicked) },
                    enabled = canEdit,
                    modifier = Modifier.weight(1f),
                )
                MetoLabeledIconButton(
                    icon = MetoIcons.Notes,
                    label = stringResource(Res.string.profile_shortcut_bio),
                    tint = accent,
                    onClick = { onAction(ProfileAction.OpenBioClicked) },
                    enabled = canEdit,
                    modifier = Modifier.weight(1f),
                )
                MetoLabeledIconButton(
                    icon = MetoIcons.Notifications,
                    label = stringResource(Res.string.profile_shortcut_notifications),
                    tint = MetoSettingColors.Storage,
                    onClick = { onAction(ProfileAction.OpenNotificationsClicked) },
                    enabled = canEdit,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/**
 * Profile settings use one existing design-system color per section: account, security and app
 * settings. Account deletion retains the error color as a destructive action.
 */
@Composable
internal fun ProfileSettingsGroup(
    state: ProfileUiState,
    onAction: (ProfileAction) -> Unit,
    onOpenStorage: () -> Unit,
    onOpenDevices: () -> Unit,
    onOpenRetention: () -> Unit,
    onOpenKeyBackup: () -> Unit = {},
    onOpenKeyRestore: () -> Unit = {},
    onOpenDeviceLink: () -> Unit = {},
    /** Whether the account holds a key backup — the one thing a reinstall depends on (ADR 0048 §2.9). */
    backupState: BackupState = BackupState.Unknown,
    onDeleteKeyBackup: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val accountColor = MetoSettingColors.Profile
    val securityColor = MetoSettingColors.Privacy
    val settingsColor = MetoSettingColors.Storage
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        ProfileGroupCaption(stringResource(Res.string.profile_group_account))
        MetoDisclosureRow(
            title = stringResource(Res.string.profile_section_details),
            onClick = { onAction(ProfileAction.OpenDetailsClicked) },
            icon = MetoIcons.Badge,
            tint = accountColor,
            supportingText = stringResource(Res.string.profile_section_details_description),
        )
        MetoDisclosureRow(
            title = stringResource(Res.string.profile_section_bio),
            onClick = { onAction(ProfileAction.OpenBioClicked) },
            icon = MetoIcons.Notes,
            tint = accountColor,
            supportingText = state.bio?.takeIf { it.isNotBlank() } ?: stringResource(Res.string.profile_section_bio_empty),
        )
        val exportSupportingText = when {
            state.latestDataExportJob?.isActive == true ->
                stringResource(Res.string.profile_export_data_subtitle_processing)
            state.latestDataExportJob?.canDownloadAt(Clock.System.now()) == true ->
                stringResource(Res.string.profile_export_data_subtitle_ready)
            else -> stringResource(Res.string.profile_export_data_subtitle)
        }
        MetoDisclosureRow(
            title = stringResource(Res.string.profile_export_data),
            onClick = { onAction(ProfileAction.OpenDataExportClicked) },
            icon = MetoIcons.Download,
            tint = accountColor,
            supportingText = exportSupportingText,
            enabled = !state.isSigningOut && !state.isDeletingAccount,
        )
        MetoDisclosureRow(
            title = stringResource(Res.string.profile_action_delete_account),
            onClick = { onAction(ProfileAction.DeleteAccountClicked) },
            icon = MetoIcons.Delete,
            tint = MaterialTheme.colorScheme.error,
            titleColor = MaterialTheme.colorScheme.error,
            supportingText = stringResource(Res.string.profile_delete_account_row_subtitle),
            enabled = !state.isSigningOut && !state.isDeletingAccount,
        )
        Spacer(Modifier.height(MetoSpacing.sm))
        ProfileGroupCaption(stringResource(Res.string.profile_group_security))
        val signedInCount = state.devices.signedInDeviceCount
        val devicesSupportingText = if (signedInCount == null) {
            stringResource(Res.string.profile_devices_row_description)
        } else if (signedInCount <= 1) {
            stringResource(Res.string.profile_devices_row_only_this)
        } else {
            pluralStringResource(Res.plurals.profile_devices_row_others, signedInCount - 1, signedInCount - 1)
        }
        MetoDisclosureRow(
            title = stringResource(Res.string.profile_devices_title),
            onClick = onOpenDevices,
            icon = MetoIcons.Devices,
            tint = securityColor,
            supportingText = devicesSupportingText,
            enabled = !state.isSigningOut && !state.isDeletingAccount,
        )
        MetoDisclosureRow(
            title = stringResource(Res.string.profile_e2ee_link_device_title),
            onClick = onOpenDeviceLink,
            icon = MetoIcons.Devices,
            tint = securityColor,
            supportingText = stringResource(Res.string.profile_e2ee_link_device_subtitle),
            enabled = !state.isSigningOut && !state.isDeletingAccount,
        )
        // The row says whether a backup exists rather than only offering to make one: a user who
        // never opened this section is one reinstall away from losing every message, and "back up
        // your key" as a standing offer does not say that nothing has happened yet (ADR 0048 §2.9).
        val backupSupportingText = when (backupState) {
            BackupState.HasBackup -> stringResource(Res.string.profile_e2ee_backup_state_backed_up)
            BackupState.NoBackup -> stringResource(Res.string.profile_e2ee_backup_state_missing)
            // The server could not be asked: say what the feature is, never that the keys are safe.
            BackupState.Unknown -> stringResource(Res.string.profile_e2ee_backup_subtitle)
        }
        MetoDisclosureRow(
            title = stringResource(Res.string.profile_e2ee_backup_title),
            onClick = onOpenKeyBackup,
            icon = MetoIcons.Lock,
            tint = securityColor,
            supportingText = backupSupportingText,
            enabled = !state.isSigningOut && !state.isDeletingAccount,
        )
        if (backupState == BackupState.HasBackup) {
            MetoDisclosureRow(
                title = stringResource(Res.string.profile_e2ee_delete_backup_title),
                onClick = onDeleteKeyBackup,
                icon = MetoIcons.LockOpen,
                tint = securityColor,
                enabled = !state.isSigningOut && !state.isDeletingAccount,
            )
        }
        MetoDisclosureRow(
            title = stringResource(Res.string.profile_e2ee_restore_title),
            onClick = onOpenKeyRestore,
            icon = MetoIcons.History,
            tint = securityColor,
            supportingText = stringResource(Res.string.profile_e2ee_restore_subtitle),
            enabled = !state.isSigningOut && !state.isDeletingAccount,
        )
        MetoDisclosureRow(
            title = stringResource(Res.string.profile_presence_privacy_title),
            onClick = { onAction(ProfileAction.OpenPresencePrivacyClicked) },
            icon = state.presenceVisibility.iconResource(),
            tint = securityColor,
            supportingText = stringResource(state.presenceVisibility.labelResource()),
            enabled = !state.isSigningOut && !state.isDeletingAccount,
        )
        MetoDisclosureRow(
            title = stringResource(Res.string.profile_blocked_row_title),
            onClick = { onAction(ProfileAction.OpenBlockedUsersClicked) },
            icon = MetoIcons.Block,
            tint = securityColor,
            supportingText = stringResource(Res.string.profile_blocked_row_description),
            enabled = !state.isSigningOut && !state.isDeletingAccount,
        )
        Spacer(Modifier.height(MetoSpacing.sm))
        ProfileGroupCaption(stringResource(Res.string.profile_group_app))
        MetoDisclosureRow(
            title = stringResource(Res.string.profile_theme_title),
            onClick = { onAction(ProfileAction.OpenThemeClicked) },
            icon = state.theme.iconResource(),
            tint = settingsColor,
            supportingText = stringResource(state.theme.labelResource()),
        )
        MetoDisclosureRow(
            title = stringResource(Res.string.profile_notifications_title),
            onClick = { onAction(ProfileAction.OpenNotificationsClicked) },
            icon = MetoIcons.Notifications,
            tint = settingsColor,
            supportingText = stringResource(Res.string.profile_section_notifications_description),
        )
        MetoDisclosureRow(
            title = stringResource(Res.string.profile_storage_row),
            onClick = onOpenStorage,
            icon = MetoIcons.Storage,
            tint = settingsColor,
            supportingText = stringResource(Res.string.profile_storage_row_description),
        )
        MetoDisclosureRow(
            title = stringResource(Res.string.retention_row_title),
            onClick = onOpenRetention,
            icon = MetoIcons.Storage,
            tint = settingsColor,
            supportingText = stringResource(Res.string.retention_row_subtitle),
        )
    }
}

/** The same section heading used by the rest of the settings surfaces. */
@Composable
private fun ProfileGroupCaption(text: String) {
    MetoSectionCaption(title = text)
}

/** The title and the one line under it that every profile sheet opens with. */
@Composable
internal fun ProfileSheetHeader(title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs)) {
        Text(text = title, style = MaterialTheme.typography.titleLarge)
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Logging out is confirmed (R-FB-7). Normally the dialog answers in the page's primary color; when
 * [pendingStickerBackupChanges] is above zero, it becomes a destructive confirmation instead
 * (ADR 0041): the copy says what will be lost and that it cannot be recovered, the disc and the
 * confirm button wear the error color, and the confirm names the consequence ("Log out anyway")
 * rather than repeating the safe label.
 */
@Composable
internal fun SignOutConfirmationDialog(
    pendingStickerBackupChanges: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val hasUnbackedStickers = pendingStickerBackupChanges > 0
    MetoAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.profile_sign_out_title),
        body = if (hasUnbackedStickers) {
            pluralStringResource(
                Res.plurals.profile_sign_out_sticker_warning,
                pendingStickerBackupChanges,
                pendingStickerBackupChanges,
            )
        } else {
            stringResource(Res.string.profile_sign_out_body)
        },
        icon = MetoIcons.Logout,
        tint = if (hasUnbackedStickers) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        confirm = MetoDialogAction(
            text = stringResource(
                if (hasUnbackedStickers) {
                    Res.string.profile_action_sign_out_anyway
                } else {
                    Res.string.profile_action_sign_out
                },
            ),
            onClick = onConfirm,
            isDestructive = hasUnbackedStickers,
        ),
        dismiss = MetoDialogAction(text = stringResource(Res.string.profile_action_cancel), onClick = onDismiss),
    )
}

@Composable
internal fun DeleteAccountConfirmationDialog(
    isSendingCode: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    MetoAlertDialog(
        onDismissRequest = { if (!isSendingCode) onDismiss() },
        title = stringResource(Res.string.profile_delete_account_confirm_title),
        body = stringResource(Res.string.profile_delete_account_confirm_body),
        icon = MetoIcons.Delete,
        confirm = MetoDialogAction(
            text = stringResource(Res.string.profile_delete_account_confirm_send_code),
            onClick = onConfirm,
            isDestructive = true,
            loading = isSendingCode,
        ),
        dismiss = MetoDialogAction(
            text = stringResource(Res.string.profile_action_cancel),
            onClick = onDismiss,
            enabled = !isSendingCode,
        ),
    )
}
