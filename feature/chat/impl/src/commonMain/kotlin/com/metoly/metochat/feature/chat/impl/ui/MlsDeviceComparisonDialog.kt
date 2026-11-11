@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.metoly.metochat.core.designsystem.component.MetoAlertDialog
import com.metoly.metochat.core.designsystem.component.MetoDialogAction
import com.metoly.metochat.core.designsystem.component.MetoLoadingIndicator
import com.metoly.metochat.core.designsystem.component.MetoSectionCaption
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_assurance_change
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_assurance_first_contact
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_assurance_rollback
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_assurance_unverified
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_assurance_verified
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_comparison_body
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_comparison_close
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_comparison_device
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_comparison_empty
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_comparison_error
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_comparison_loading
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_comparison_mark
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_comparison_number
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_comparison_retry
import kotlinx.collections.immutable.ImmutableList
import org.jetbrains.compose.resources.stringResource

/** Shows MLS credential comparisons separately from the legacy chat-key number and QR. */
@Composable
internal fun MlsDeviceComparisonDialog(
    comparisons: ImmutableList<MlsDeviceComparisonUi>,
    isLoading: Boolean,
    isLoaded: Boolean,
    hasError: Boolean,
    markingPeerDeviceId: String?,
    onRetry: () -> Unit,
    onMarkCompared: (MlsDeviceComparisonUi) -> Unit,
    onDismiss: () -> Unit,
) {
    val markable = comparisons.filter(MlsDeviceComparisonUi::canMarkCompared)
    val actions = markable.map { comparison ->
        MetoDialogAction(
            text = stringResource(
                Res.string.chat_mls_comparison_mark,
                comparison.peerDeviceId.takeLast(8),
            ),
            onClick = { onMarkCompared(comparison) },
            enabled = markingPeerDeviceId == null,
            loading = markingPeerDeviceId == comparison.peerDeviceId,
        )
    }
    MetoAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.chat_mls_comparison_dialog_title),
        body = stringResource(Res.string.chat_mls_comparison_body),
        tint = MetoSettingColors.Privacy,
        confirm = when {
            actions.isNotEmpty() -> actions.first()
            hasError -> MetoDialogAction(
                text = stringResource(Res.string.chat_mls_comparison_retry),
                onClick = onRetry,
                loading = isLoading,
            )
            else -> null
        },
        alternatives = actions.drop(1) + listOfNotNull(
            if (hasError && actions.isNotEmpty()) MetoDialogAction(
                text = stringResource(Res.string.chat_mls_comparison_retry),
                onClick = onRetry,
                loading = isLoading,
            ) else null,
        ),
        dismiss = MetoDialogAction(
            text = stringResource(Res.string.chat_mls_comparison_close),
            onClick = onDismiss,
        ),
    ) {
        when {
            isLoading -> MetoLoadingIndicator(label = stringResource(Res.string.chat_mls_comparison_loading))
            isLoaded && comparisons.isEmpty() && hasError -> Text(
                text = stringResource(Res.string.chat_mls_comparison_error),
                style = MaterialTheme.typography.bodyMedium,
            )
            isLoaded && comparisons.isEmpty() -> Text(
                text = stringResource(Res.string.chat_mls_comparison_empty),
                style = MaterialTheme.typography.bodyMedium,
            )
            else -> Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.md)) {
                if (hasError) {
                    Text(
                        text = stringResource(Res.string.chat_mls_comparison_error),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                comparisons.forEach { comparison ->
                    MlsDeviceComparisonRow(comparison)
                }
            }
        }
    }
}

@Composable
private fun MlsDeviceComparisonRow(comparison: MlsDeviceComparisonUi) {
    Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
        MetoSectionCaption(
            title = stringResource(
                Res.string.chat_mls_comparison_device,
                comparison.localDeviceId.takeLast(8),
                comparison.localKeyVersion,
                comparison.peerDeviceId.takeLast(8),
                comparison.peerKeyVersion,
            ),
        )
        MetoSectionCaption(title = mlsAssuranceLabel(comparison.assuranceLabelKey))
        MetoSectionCaption(title = stringResource(Res.string.chat_mls_comparison_number))
        SafetyNumberBlock(comparison.safetyNumber, groupSize = 5)
    }
}

@Composable
private fun mlsAssuranceLabel(labelKey: String): String = stringResource(
    when (labelKey) {
        "security.banner.first_contact" -> Res.string.chat_mls_assurance_first_contact
        "security.banner.unverified" -> Res.string.chat_mls_assurance_unverified
        "security.banner.change_unreviewed" -> Res.string.chat_mls_assurance_change
        "security.banner.rollback_detected" -> Res.string.chat_mls_assurance_rollback
        "security.banner.verified" -> Res.string.chat_mls_assurance_verified
        else -> Res.string.chat_mls_assurance_unverified
    },
)
