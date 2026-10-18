@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.groups.impl.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import com.metoly.metochat.core.designsystem.component.MetoAlertDialog
import com.metoly.metochat.core.designsystem.component.MetoDialogAction
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.feature.groups.impl.resources.Res
import com.metoly.metochat.feature.groups.impl.resources.groups_action_cancel
import com.metoly.metochat.feature.groups.impl.resources.groups_action_leave_confirm
import com.metoly.metochat.feature.groups.impl.resources.groups_action_remove_confirm
import com.metoly.metochat.feature.groups.impl.resources.groups_group_untitled
import com.metoly.metochat.feature.groups.impl.resources.groups_leave_body
import com.metoly.metochat.feature.groups.impl.resources.groups_leave_title
import com.metoly.metochat.feature.groups.impl.resources.groups_remove_member_body
import com.metoly.metochat.feature.groups.impl.resources.groups_remove_member_title
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.stringResource

/** Leaving is final for the member: asked once, over the settings (R-FB-7). */
@Composable
internal fun LeaveGroupDialog(dialog: GroupDialogUi.Manage, onAction: (GroupsAction) -> Unit) {
    val groupName = dialog.title.ifBlank { stringResource(Res.string.groups_group_untitled) }
    DestructiveConfirmationDialog(
        title = stringResource(Res.string.groups_leave_title, groupName),
        body = stringResource(Res.string.groups_leave_body),
        confirmText = stringResource(Res.string.groups_action_leave_confirm),
        isRunning = dialog.isLeaving,
        onConfirm = { onAction(GroupsAction.ConfirmLeave) },
        onDismiss = { onAction(GroupsAction.DismissLeave) },
        icon = MetoIcons.Logout,
    )
}

/** Removing a member is destructive for them: named, and asked once (R-FB-7). */
@Composable
internal fun RemoveMemberDialog(
    member: GroupMemberUi,
    dialog: GroupDialogUi.Manage,
    onAction: (GroupsAction) -> Unit,
) {
    val groupName = dialog.title.ifBlank { stringResource(Res.string.groups_group_untitled) }
    DestructiveConfirmationDialog(
        title = stringResource(Res.string.groups_remove_member_title, member.title),
        body = stringResource(Res.string.groups_remove_member_body, groupName),
        confirmText = stringResource(Res.string.groups_action_remove_confirm),
        isRunning = dialog.isSavingMembers,
        onConfirm = { onAction(GroupsAction.ConfirmRemoveMember) },
        onDismiss = { onAction(GroupsAction.DismissRemoveMember) },
        icon = MetoIcons.Remove,
    )
}

/**
 * The app's confirmation of a destructive step: the question as the title, what it means as the
 * body, the step itself in the error colour. While it runs the dialog stays and does not react.
 */
@Composable
private fun DestructiveConfirmationDialog(
    title: String,
    body: String,
    confirmText: String,
    isRunning: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    icon: DrawableResource,
) {
    MetoAlertDialog(
        onDismissRequest = onDismiss,
        title = title,
        body = body,
        icon = icon,
        tint = MaterialTheme.colorScheme.error,
        confirm = MetoDialogAction(text = confirmText, onClick = onConfirm, loading = isRunning, isDestructive = true),
        dismiss = MetoDialogAction(text = stringResource(Res.string.groups_action_cancel), onClick = onDismiss),
    )
}
