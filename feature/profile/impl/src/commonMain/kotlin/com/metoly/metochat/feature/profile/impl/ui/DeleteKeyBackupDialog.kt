@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.runtime.Composable
import com.metoly.metochat.core.designsystem.component.MetoAlertDialog
import com.metoly.metochat.core.designsystem.component.MetoDialogAction
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_delete_backup_body
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_delete_backup_cancel
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_delete_backup_confirm
import com.metoly.metochat.feature.profile.impl.resources.profile_e2ee_delete_backup_title
import org.jetbrains.compose.resources.stringResource

/**
 * The confirmation in front of deleting the account's key backup (ADR 0048 §2.9).
 *
 * It is drawn as the app's dialog (R-COMP-52) and in the error color, because the action takes
 * something away for good: the key on this device stays, the ability to recover it after a
 * reinstall does not, and no support flow can bring it back. The safe answer is the filled one here
 * — the dialog asks a question whose careless answer is irreversible.
 */
@Composable
internal fun DeleteKeyBackupDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    MetoAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.profile_e2ee_delete_backup_title),
        body = stringResource(Res.string.profile_e2ee_delete_backup_body),
        icon = MetoIcons.LockOpen,
        tint = MetoSettingColors.Privacy,
        confirm = MetoDialogAction(
            text = stringResource(Res.string.profile_e2ee_delete_backup_confirm),
            onClick = onConfirm,
            isDestructive = true,
        ),
        dismiss = MetoDialogAction(
            text = stringResource(Res.string.profile_e2ee_delete_backup_cancel),
            onClick = onDismiss,
        ),
    )
}
