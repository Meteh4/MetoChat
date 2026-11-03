@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.groups.impl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoDisclosureRow
import com.metoly.metochat.core.designsystem.component.MetoEditableAvatar
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.component.MetoSectionCaption
import com.metoly.metochat.core.designsystem.component.MetoSettingTile
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.conversation.ConversationRole
import com.metoly.metochat.core.ui.avatar.MetoAvatar
import com.metoly.metochat.feature.groups.impl.resources.Res
import com.metoly.metochat.feature.groups.impl.resources.groups_action_leave
import com.metoly.metochat.feature.groups.impl.resources.groups_leave_pending_title
import com.metoly.metochat.feature.groups.impl.resources.groups_leave_pending_body
import com.metoly.metochat.feature.groups.impl.resources.groups_group_untitled
import com.metoly.metochat.feature.groups.impl.resources.groups_info_members_hint
import com.metoly.metochat.feature.groups.impl.resources.groups_info_members_hint_member
import com.metoly.metochat.feature.groups.impl.resources.groups_info_view_members
import com.metoly.metochat.feature.groups.impl.resources.groups_notifications_mentions_note
import com.metoly.metochat.feature.groups.impl.resources.groups_photo_change_description
import com.metoly.metochat.feature.groups.impl.resources.groups_photo_title
import com.metoly.metochat.feature.groups.impl.resources.groups_role_admin_short
import com.metoly.metochat.feature.groups.impl.resources.groups_section_group
import com.metoly.metochat.feature.groups.impl.resources.groups_section_you
import com.metoly.metochat.feature.groups.impl.resources.groups_settings_summary
import com.metoly.metochat.feature.groups.impl.resources.groups_tile_members
import com.metoly.metochat.feature.groups.impl.resources.groups_tile_name
import com.metoly.metochat.feature.groups.impl.resources.groups_you
import org.jetbrains.compose.resources.stringResource

private val MemberPreviewWidth = 76.dp
private const val MemberPreviewLimit = 8

/** A dedicated, scrollable group profile; management pages are shared with the settings sheet. */
@Composable
internal fun GroupInfoOverview(
    dialog: GroupDialogUi.Manage,
    onAction: (GroupsAction) -> Unit,
    onPickGroupPhoto: () -> Unit,
    topInset: Dp,
) {
    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(start = MetoSpacing.lg, end = MetoSpacing.lg, top = topInset + MetoSpacing.sm, bottom = MetoSpacing.xl),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        GroupInfoHero(dialog, onAction, onPickGroupPhoto)

        MetoSectionCaption(
            title = stringResource(Res.string.groups_tile_members),
            badge = memberCountText(dialog.members.size),
            modifier = Modifier.padding(top = MetoSpacing.md),
        )
        GroupInfoMembers(dialog, onAction)
        MetoDisclosureRow(
            title = stringResource(Res.string.groups_info_view_members),
            supportingText = stringResource(
                if (dialog.canManage) Res.string.groups_info_members_hint else Res.string.groups_info_members_hint_member,
            ),
            icon = MetoIcons.Groups,
            tint = MetoSettingColors.Members,
            enabled = !dialog.isBusy,
            onClick = { onAction(GroupsAction.OpenSettingsPage(GroupSettingsPage.Members)) },
        )

        MetoSectionCaption(stringResource(Res.string.groups_section_group), modifier = Modifier.padding(top = MetoSpacing.md))
        if (dialog.canManage) {
            MetoDisclosureRow(
                title = stringResource(Res.string.groups_tile_name),
                supportingText = dialog.title.ifBlank { stringResource(Res.string.groups_group_untitled) },
                icon = MetoIcons.Badge,
                tint = MetoSettingColors.Profile,
                enabled = !dialog.isBusy,
                onClick = { onAction(GroupsAction.OpenSettingsPage(GroupSettingsPage.Name)) },
            )
        }
        GroupNotificationsTile(notifications = dialog.notifications, enabled = !dialog.isBusy, onAction = onAction)
        Text(
            stringResource(Res.string.groups_notifications_mentions_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = MetoSpacing.xs),
        )

        MetoSectionCaption(stringResource(Res.string.groups_section_you), modifier = Modifier.padding(top = MetoSpacing.md))
        MetoSettingTile(
            title = stringResource(if (dialog.leavePending) Res.string.groups_leave_pending_title
                else Res.string.groups_action_leave),
            supportingText = if (dialog.leavePending) stringResource(Res.string.groups_leave_pending_body) else null,
            icon = MetoIcons.Logout,
            tint = MaterialTheme.colorScheme.error,
            titleColor = MaterialTheme.colorScheme.error,
            enabled = !dialog.isBusy,
            onClick = { onAction(GroupsAction.RequestLeave) },
        )
    }
}

@Composable
private fun GroupInfoHero(dialog: GroupDialogUi.Manage, onAction: (GroupsAction) -> Unit, onPickGroupPhoto: () -> Unit) {
    MetoGlassSurface(modifier = Modifier.fillMaxWidth(), tint = MetoSettingColors.Members.copy(alpha = 0.08f)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            val photoDescription = stringResource(Res.string.groups_photo_title)
            if (dialog.canManage) {
                MetoEditableAvatar(
                    onEditClick = {
                        if (dialog.photoPath == null && dialog.photoInline == null) onPickGroupPhoto()
                        else onAction(GroupsAction.OpenSettingsPage(GroupSettingsPage.Photo))
                    },
                    editContentDescription = stringResource(Res.string.groups_photo_change_description),
                    enabled = !dialog.isBusy || dialog.isSavingPhoto,
                    isBusy = dialog.isSavingPhoto,
                ) { size ->
                    GroupPhotoAvatar(dialog.photoPath, size, contentDescription = photoDescription,
                        groupId = dialog.groupId, photoInline = dialog.photoInline)
                }
            } else {
                GroupPhotoAvatar(dialog.photoPath, MetoSpacing.editableAvatarSize,
                    contentDescription = photoDescription, groupId = dialog.groupId,
                    photoInline = dialog.photoInline)
            }
            Text(
                text = dialog.title.ifBlank { stringResource(Res.string.groups_group_untitled) },
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = MetoSpacing.sm),
            )
            Text(
                text = stringResource(Res.string.groups_settings_summary,
                    memberCountText(dialog.members.size), adminCountText(dialog.adminCount)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Only show presence already supplied by the privacy-filtered group state. */
@Composable
private fun GroupInfoMembers(dialog: GroupDialogUi.Manage, onAction: (GroupsAction) -> Unit) {
    if (dialog.members.isEmpty()) return
    MetoGlassSurface(modifier = Modifier.fillMaxWidth(), tint = MetoSettingColors.Members.copy(alpha = 0.04f)) {
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(MetoSpacing.md),
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            items(dialog.members.take(MemberPreviewLimit), key = { it.id }) { member ->
                val isSelf = member.id == dialog.currentUserId
                val label = if (isSelf) stringResource(Res.string.groups_you) else member.title
                Column(
                    modifier = Modifier.width(MemberPreviewWidth).clip(MaterialTheme.shapes.medium)
                        .then(if (!isSelf) Modifier.clickable(enabled = !dialog.isBusy, role = Role.Button) {
                            onAction(GroupsAction.OpenMember(member.id))
                        } else Modifier)
                        .padding(vertical = MetoSpacing.xs),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
                ) {
                    MetoAvatar(imageUrl = member.avatarUrl, contentDescription = null,
                        userId = member.id, size = MetoSpacing.floatingActionButtonSize,
                        isOnline = if (isSelf) null else member.isOnline)
                    Text(label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (member.role == ConversationRole.Admin) {
                        Box(Modifier.background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
                            .padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xxs)) {
                            Text(stringResource(Res.string.groups_role_admin_short),
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }
                }
            }
        }
    }
}
