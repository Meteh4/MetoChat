@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.groups.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.metoly.metochat.core.designsystem.component.MetoDisclosureRow
import com.metoly.metochat.core.designsystem.component.MetoDropdownMenu
import com.metoly.metochat.core.designsystem.component.MetoEditableAvatar
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.component.rememberMetoModalBottomSheetState
import com.metoly.metochat.core.designsystem.component.MetoGlassToggle
import com.metoly.metochat.core.designsystem.component.MetoSettingTile
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.notification.MuteDuration
import com.metoly.metochat.core.ui.time.asString
import com.metoly.metochat.feature.groups.impl.resources.Res
import com.metoly.metochat.feature.groups.impl.resources.groups_action_leave
import com.metoly.metochat.feature.groups.impl.resources.groups_leave_pending_title
import com.metoly.metochat.feature.groups.impl.resources.groups_leave_pending_body
import com.metoly.metochat.feature.groups.impl.resources.groups_group_untitled
import com.metoly.metochat.feature.groups.impl.resources.groups_notifications_mentions_note
import com.metoly.metochat.feature.groups.impl.resources.groups_notifications_muted
import com.metoly.metochat.feature.groups.impl.resources.groups_notifications_muted_until
import com.metoly.metochat.feature.groups.impl.resources.groups_notifications_muted_until_day
import com.metoly.metochat.feature.groups.impl.resources.groups_notifications_on
import com.metoly.metochat.feature.groups.impl.resources.groups_photo_change_description
import com.metoly.metochat.feature.groups.impl.resources.groups_photo_title
import com.metoly.metochat.feature.groups.impl.resources.groups_section_group
import com.metoly.metochat.feature.groups.impl.resources.groups_section_you
import com.metoly.metochat.feature.groups.impl.resources.groups_settings_summary
import com.metoly.metochat.feature.groups.impl.resources.groups_tile_members
import com.metoly.metochat.feature.groups.impl.resources.groups_tile_name
import com.metoly.metochat.feature.groups.impl.resources.groups_tile_notifications
import org.jetbrains.compose.resources.stringResource

/**
 * A group's settings (ADR 0018), in the language of the profile tab: the photo with its glass
 * pencil (administrators), the name and the member count, then tiles — the name and the members
 * open sheets of their own over this one, the notifications switch right here — and, apart from
 * the rest, leaving the group. Administrators see the tiles that change the group; a member sees
 * the members, their own notifications and the way out.
 *
 * Confirmations (removing a member, leaving) are dialogs over the sheet, so the sheet is still
 * there when the answer is "no". While a request runs nothing can be dismissed (R-FB-6).
 *
 * @param toastState The feedback of these sheets (a photo or name that cannot be saved, a member
 * that cannot be added); the sheet on top hosts it, since the screen's host is hidden behind.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GroupSettingsSheet(
    dialog: GroupDialogUi.Manage,
    toastState: MetoToastState,
    onAction: (GroupsAction) -> Unit,
    onPickGroupPhoto: () -> Unit,
) {
    val isBusyState = rememberUpdatedState(dialog.isBusy)
    val sheetState = rememberMetoModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target -> !isBusyState.value || target != SheetValue.Hidden },
    )

    MetoGlassModalBottomSheet(
        onDismissRequest = { if (!isBusyState.value) onAction(GroupsAction.DismissDialog) },
        sheetState = sheetState,
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = MetoSpacing.formMaxWidth)
                .fillMaxWidth(),
        ) {
            GroupSettingsOverview(dialog = dialog, onAction = onAction, onPickGroupPhoto = onPickGroupPhoto)
            // A page sheet on top hosts the feedback while it is open; the photo page's actions
            // come straight back here, so a message about them is shown here.
            if (dialog.page == GroupSettingsPage.Overview) GroupSheetToast(toastState)
        }
    }

    GroupSettingsPages(
        dialog = dialog,
        toastState = toastState,
        onAction = onAction,
        onPickGroupPhoto = onPickGroupPhoto,
    )
}

/**
 * What opens over the overview — the photo, name and members sheets, and the confirmations —
 * composed only while open; shared by the settings sheet and the group info screen (ADR 0029).
 */
@Composable
internal fun GroupSettingsPages(
    dialog: GroupDialogUi.Manage,
    toastState: MetoToastState,
    onAction: (GroupsAction) -> Unit,
    onPickGroupPhoto: () -> Unit,
) {
    when (dialog.page) {
        GroupSettingsPage.Overview -> Unit
        GroupSettingsPage.Photo -> GroupPhotoSheet(
            dialog = dialog,
            onAction = onAction,
            onPickGroupPhoto = onPickGroupPhoto,
        )
        GroupSettingsPage.Name -> GroupNameSheet(dialog = dialog, toastState = toastState, onAction = onAction)
        GroupSettingsPage.Members -> GroupMembersSheet(dialog = dialog, toastState = toastState, onAction = onAction)
    }
    dialog.pendingRemoval?.let { member ->
        RemoveMemberDialog(member = member, dialog = dialog, onAction = onAction)
    }
    if (dialog.isLeaveConfirmationVisible) {
        LeaveGroupDialog(dialog = dialog, onAction = onAction)
    }
}

/**
 * The overview page: the group's photo and name, then its tiles, then the way out. The settings
 * sheet's body, and the group info screen's (ADR 0029).
 */
@Composable
internal fun GroupSettingsOverview(
    dialog: GroupDialogUi.Manage,
    onAction: (GroupsAction) -> Unit,
    onPickGroupPhoto: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MetoSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        GroupSettingsHeader(
            dialog = dialog,
            onEditPhoto = {
                // Without a photo there is nothing to remove: straight to the library.
                if (dialog.photoPath == null && dialog.photoInline == null) {
                    onPickGroupPhoto()
                } else {
                    onAction(GroupsAction.OpenSettingsPage(GroupSettingsPage.Photo))
                }
            },
        )
        Spacer(Modifier.height(MetoSpacing.md))
        GroupSectionCaption(stringResource(Res.string.groups_section_group))
        if (dialog.canManage) {
            MetoDisclosureRow(
                title = stringResource(Res.string.groups_tile_name),
                onClick = { onAction(GroupsAction.OpenSettingsPage(GroupSettingsPage.Name)) },
                icon = MetoIcons.Badge,
                tint = MetoSettingColors.Profile,
                supportingText = dialog.title.ifBlank { stringResource(Res.string.groups_group_untitled) },
                enabled = !dialog.isBusy,
            )
        }
        MetoDisclosureRow(
            title = stringResource(Res.string.groups_tile_members),
            onClick = { onAction(GroupsAction.OpenSettingsPage(GroupSettingsPage.Members)) },
            icon = MetoIcons.Groups,
            tint = MetoSettingColors.Members,
            supportingText = membersPreview(dialog),
            enabled = !dialog.isBusy,
        )
        Spacer(Modifier.height(MetoSpacing.sm))
        GroupSectionCaption(stringResource(Res.string.groups_section_you))
        GroupNotificationsTile(
            notifications = dialog.notifications,
            enabled = !dialog.isBusy,
            onAction = onAction,
        )
        // What a mute leaves on: a message that calls this member by name (ADR 0040, F-04).
        Text(
            text = stringResource(Res.string.groups_notifications_mentions_note),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = MetoSpacing.xs),
        )
        Spacer(Modifier.height(MetoSpacing.md))
        MetoSettingTile(
            title = stringResource(if (dialog.leavePending) Res.string.groups_leave_pending_title
                else Res.string.groups_action_leave),
            supportingText = if (dialog.leavePending) stringResource(Res.string.groups_leave_pending_body) else null,
            onClick = { onAction(GroupsAction.RequestLeave) },
            icon = MetoIcons.Logout,
            tint = colors.error,
            titleColor = colors.error,
            enabled = !dialog.isBusy,
        )
        Spacer(Modifier.height(MetoSpacing.lg))
    }
}

/** The group as it is: its photo (editable by administrators), its name and who is in it. */
@Composable
private fun GroupSettingsHeader(dialog: GroupDialogUi.Manage, onEditPhoto: () -> Unit) {
    val photoDescription = stringResource(Res.string.groups_photo_title)
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = MetoSpacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
    ) {
        if (dialog.canManage) {
            MetoEditableAvatar(
                onEditClick = onEditPhoto,
                editContentDescription = stringResource(Res.string.groups_photo_change_description),
                enabled = !dialog.isBusy || dialog.isSavingPhoto,
                isBusy = dialog.isSavingPhoto,
            ) { avatarSize ->
                GroupPhotoAvatar(photoPath = dialog.photoPath, photoInline = dialog.photoInline,
                    size = avatarSize, contentDescription = photoDescription, groupId = dialog.groupId)
            }
        } else {
            GroupPhotoAvatar(
                photoPath = dialog.photoPath,
                photoInline = dialog.photoInline,
                groupId = dialog.groupId,
                size = MetoSpacing.editableAvatarSize,
                contentDescription = photoDescription,
            )
        }
        Spacer(Modifier.height(MetoSpacing.sm))
        Text(
            text = dialog.title.ifBlank { stringResource(Res.string.groups_group_untitled) },
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = stringResource(
                Res.string.groups_settings_summary,
                memberCountText(dialog.members.size),
                adminCountText(dialog.adminCount),
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * The notifications of this group for the signed-in user: on, or muted (and until when). The
 * switch is "notifications on"; switching them off asks for how long, in the app's menu anchored
 * at the switch, and switching them back on needs no question.
 */
@Composable
internal fun GroupNotificationsTile(
    notifications: GroupNotificationsUi,
    enabled: Boolean,
    onAction: (GroupsAction) -> Unit,
) {
    var isDurationMenuOpen by remember { mutableStateOf(false) }
    val canChange = enabled && !notifications.isSaving
    val turnOff = { isDurationMenuOpen = true }
    val turnOn = { onAction(GroupsAction.UnmuteGroup) }
    val supporting = when (val end = notifications.mutedUntil) {
        null -> stringResource(
            if (notifications.isMuted) Res.string.groups_notifications_muted else Res.string.groups_notifications_on,
        )
        is MuteEndUi.Today -> stringResource(Res.string.groups_notifications_muted_until, end.time)
        is MuteEndUi.OnDay -> stringResource(
            Res.string.groups_notifications_muted_until_day,
            end.day.asString(),
            end.time,
        )
    }

    MetoSettingTile(
        title = stringResource(Res.string.groups_tile_notifications),
        onClick = {
            if (canChange) {
                if (notifications.isMuted) turnOn() else turnOff()
            }
        },
        icon = if (notifications.isMuted) MetoIcons.NotificationsOff else MetoIcons.Notifications,
        tint = MetoSettingColors.Notifications,
        supportingText = supporting,
        enabled = enabled,
        trailing = {
            Box {
                MetoGlassToggle(
                    checked = !notifications.isMuted,
                    onCheckedChange = { on -> if (on) turnOn() else turnOff() },
                    enabled = canChange,
                )
                MetoDropdownMenu(expanded = isDurationMenuOpen, onDismissRequest = { isDurationMenuOpen = false }) {
                    MuteDuration.entries.forEach { duration ->
                        item(duration.label(), onClick = { onAction(GroupsAction.MuteGroup(duration)) })
                    }
                }
            }
        },
    )
}

/** The quiet label over a group of tiles, as on the profile tab. */
@Composable
private fun GroupSectionCaption(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = MetoSpacing.xs),
    )
}
