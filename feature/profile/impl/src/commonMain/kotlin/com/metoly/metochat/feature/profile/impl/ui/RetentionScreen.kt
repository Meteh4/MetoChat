@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.metoly.metochat.core.designsystem.component.MetoAlertDialog
import com.metoly.metochat.core.designsystem.component.MetoDialogAction
import com.metoly.metochat.core.designsystem.component.MetoDisclosureRow
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.retention_confirm_body
import com.metoly.metochat.feature.profile.impl.resources.retention_confirm_cancel
import com.metoly.metochat.feature.profile.impl.resources.retention_confirm_delete
import com.metoly.metochat.feature.profile.impl.resources.retention_confirm_title
import com.metoly.metochat.feature.profile.impl.resources.retention_hidden_label
import com.metoly.metochat.feature.profile.impl.resources.retention_last_run_label
import com.metoly.metochat.feature.profile.impl.resources.retention_never
import com.metoly.metochat.feature.profile.impl.resources.retention_run_now_action
import com.metoly.metochat.feature.profile.impl.resources.retention_storage_label
import com.metoly.metochat.feature.profile.impl.resources.retention_subtitle
import com.metoly.metochat.feature.profile.impl.resources.retention_title
import com.metoly.metochat.feature.profile.impl.resources.retention_tombstones_label
import org.jetbrains.compose.resources.stringResource

/**
 * The data retention screen: shows the last cleanup run, the TTL settings, and offers a
 * "Run cleanup now" action with an explicit confirmation dialog (destructive, cannot be undone).
 *
 * Composed as sheet content over the profile screen (R-NAV-16: transient menus and confirmations
 * are UI state, not destinations).
 */
@Composable
internal fun RetentionScreen(
    state: RetentionUiState,
    onAction: (RetentionAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
    ) {
        Text(
            text = stringResource(Res.string.retention_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(Res.string.retention_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(Modifier.height(MetoSpacing.md))

        // TTL info rows.
        MetoDisclosureRow(
            title = stringResource(Res.string.retention_tombstones_label),
            onClick = { },
            supportingText = "30 days",
            icon = MetoIcons.Delete,
            tint = MaterialTheme.colorScheme.error,
            enabled = false,
        )
        MetoDisclosureRow(
            title = stringResource(Res.string.retention_hidden_label),
            onClick = { },
            supportingText = "90 days",
            icon = MetoIcons.Delete,
            tint = MaterialTheme.colorScheme.error,
            enabled = false,
        )
        MetoDisclosureRow(
            title = stringResource(Res.string.retention_storage_label),
            onClick = { },
            supportingText = "Daily sweep",
            icon = MetoIcons.Storage,
            tint = MetoSettingColors.Storage,
            enabled = false,
        )

        Spacer(Modifier.height(MetoSpacing.md))

        // Last run info.
        if (state.hasRuns) {
            val latest = state.latestRun!!
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            ) {
                Text(
                    text = stringResource(Res.string.retention_last_run_label),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = latest.status,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = "${latest.tombstonesDeleted} tombstones · ${latest.hiddenDeleted} hidden · ${latest.storageOrphansDeleted} storage orphans",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Text(
                text = stringResource(Res.string.retention_never),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(Modifier.height(MetoSpacing.lg))

        // Run now button.
        MetoPrimaryButton(
            text = stringResource(Res.string.retention_run_now_action),
            onClick = { onAction(RetentionAction.RunCleanupClicked) },
            enabled = !state.isRunning,
            loading = state.isRunning,
        )

        Spacer(Modifier.height(MetoSpacing.md))

        // Run history.
        if (state.hasRuns) {
            Text(
                text = "Cleanup history",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(items = state.runs) { run ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = MetoSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = run.status,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (run.status == "completed") MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        Text(
                            text = "${run.tombstonesDeleted} + ${run.hiddenDeleted} + ${run.storageOrphansDeleted}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    // Confirmation dialog (R-COMP-43: MetoAlertDialog over the sheet's backdrop).
    if (state.isConfirmDialogOpen) {
        MetoAlertDialog(
            onDismissRequest = { onAction(RetentionAction.CancelConfirm) },
            title = stringResource(Res.string.retention_confirm_title),
            body = stringResource(Res.string.retention_confirm_body),
            icon = MetoIcons.Delete,
            tint = MaterialTheme.colorScheme.error,
            confirm = MetoDialogAction(
                text = stringResource(Res.string.retention_confirm_delete),
                onClick = { onAction(RetentionAction.ConfirmRun) },
                isDestructive = true,
                loading = state.isRunning,
            ),
            dismiss = MetoDialogAction(
                text = stringResource(Res.string.retention_confirm_cancel),
                onClick = { onAction(RetentionAction.CancelConfirm) },
                enabled = !state.isRunning,
            ),
        )
    }
}
