@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

/**
 * The notification settings of the profile's notifications sheet: what the server sends (the
 * switches) and what this device may show (the permission). Kept apart from the sheet so both
 * stay readable.
 */
package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.component.MetoGlassToggle
import com.metoly.metochat.core.designsystem.component.MetoGlassToggleDefaults
import com.metoly.metochat.core.designsystem.component.MetoSecondaryButton
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.notification.PushPermission
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.profile_notifications_error_device
import com.metoly.metochat.feature.profile.impl.resources.profile_notifications_error_network
import com.metoly.metochat.feature.profile.impl.resources.profile_notifications_error_session_expired
import com.metoly.metochat.feature.profile.impl.resources.profile_notifications_error_unknown
import com.metoly.metochat.feature.profile.impl.resources.profile_notifications_friend_requests
import com.metoly.metochat.feature.profile.impl.resources.profile_notifications_groups
import com.metoly.metochat.feature.profile.impl.resources.profile_notifications_mentions
import com.metoly.metochat.feature.profile.impl.resources.profile_notifications_mentions_description
import com.metoly.metochat.feature.profile.impl.resources.profile_notifications_messages
import com.metoly.metochat.feature.profile.impl.resources.profile_notifications_no_push_disabled
import com.metoly.metochat.feature.profile.impl.resources.profile_notifications_permission_action
import com.metoly.metochat.feature.profile.impl.resources.profile_notifications_permission_body
import com.metoly.metochat.feature.profile.impl.resources.profile_notifications_permission_settings
import com.metoly.metochat.feature.profile.impl.resources.profile_notifications_permission_title
import com.metoly.metochat.feature.profile.impl.resources.profile_notifications_preview
import com.metoly.metochat.feature.profile.impl.resources.profile_notifications_preview_description
import com.metoly.metochat.feature.profile.impl.ui.ProfileSectionColors
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * What the server sends (the switches) and what this device may show (the permission). A single
 * conversation can be silenced on top of this, from the chat's own menu.
 */
@Composable
internal fun NotificationSettingsSection(
    settings: NotificationSettingsUiState,
    onAction: (ProfileAction) -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenNotificationSettings: (() -> Unit)?,
    canPromptForNotifications: Boolean,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        MetoGlassSurface(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(vertical = MetoSpacing.xs)) {
                if (settings.isPushSupported && settings.permission != PushPermission.Granted) {
                    PermissionRow(
                        canPrompt = settings.permission != PushPermission.Denied || canPromptForNotifications,
                        onRequestNotificationPermission = onRequestNotificationPermission,
                        onOpenNotificationSettings = onOpenNotificationSettings,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                NotificationSwitchRow(
                    title = stringResource(Res.string.profile_notifications_messages),
                    checked = settings.messagesEnabled,
                    enabled = !settings.isSaving,
                    onCheckedChange = { onAction(ProfileAction.MessagesToggled(it)) },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                NotificationSwitchRow(
                    title = stringResource(Res.string.profile_notifications_groups),
                    checked = settings.groupsEnabled,
                    enabled = !settings.isSaving,
                    onCheckedChange = { onAction(ProfileAction.GroupsToggled(it)) },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                NotificationSwitchRow(
                    title = stringResource(Res.string.profile_notifications_mentions),
                    description = stringResource(Res.string.profile_notifications_mentions_description),
                    checked = settings.mentionsEnabled,
                    enabled = !settings.isSaving,
                    onCheckedChange = { onAction(ProfileAction.MentionsToggled(it)) },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                NotificationSwitchRow(
                    title = stringResource(Res.string.profile_notifications_friend_requests),
                    checked = settings.friendRequestsEnabled,
                    enabled = !settings.isSaving,
                    onCheckedChange = { onAction(ProfileAction.FriendRequestsToggled(it)) },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                NotificationSwitchRow(
                    title = stringResource(Res.string.profile_notifications_preview),
                    description = stringResource(Res.string.profile_notifications_preview_description),
                    checked = settings.previewEnabled,
                    enabled = !settings.isSaving,
                    onCheckedChange = { onAction(ProfileAction.MessagePreviewToggled(it)) },
                )
            }
        }
        if (!settings.isPushSupported) {
            Text(
                text = stringResource(Res.string.profile_notifications_no_push_disabled),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Notifications are off for this device. [canPrompt] says whether the platform would still show its
 * prompt; when it would not, the button opens the app's page in the system settings instead (the
 * same pattern as the photo library access in the chat).
 */
@Composable
private fun PermissionRow(
    canPrompt: Boolean,
    onRequestNotificationPermission: () -> Unit,
    onOpenNotificationSettings: (() -> Unit)?,
) {
    val action: (() -> Unit)? = if (canPrompt) onRequestNotificationPermission else onOpenNotificationSettings
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
    ) {
        Text(
            text = stringResource(Res.string.profile_notifications_permission_title),
            style = MaterialTheme.typography.bodyLarge,
        )
        Text(
            text = stringResource(Res.string.profile_notifications_permission_body),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (action != null) {
            MetoSecondaryButton(
                text = stringResource(
                    // Where the platform has no page of its own (desktop) there is nothing to open.
                    if (canPrompt || onOpenNotificationSettings == null) {
                        Res.string.profile_notifications_permission_action
                    } else {
                        Res.string.profile_notifications_permission_settings
                    },
                ),
                onClick = action,
                icon = {
                    Icon(
                        painter = painterResource(MetoIcons.Notifications),
                        contentDescription = null,
                        tint = ProfileSectionColors.App,
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun NotificationSwitchRow(
    title: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    description: String? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            description?.let {
                Text(text = it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        MetoGlassToggle(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = MetoGlassToggleDefaults.colors(
                coreColor = ProfileSectionColors.App,
                glowColor = ProfileSectionColors.App,
            ),
        )
    }
}

internal fun NotificationFailureReason.message(): StringResource = when (this) {
    NotificationFailureReason.Network -> Res.string.profile_notifications_error_network
    NotificationFailureReason.SessionExpired -> Res.string.profile_notifications_error_session_expired
    NotificationFailureReason.Device -> Res.string.profile_notifications_error_device
    NotificationFailureReason.Unknown -> Res.string.profile_notifications_error_unknown
}
