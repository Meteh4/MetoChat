@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.component.MetoSettingTile
import com.metoly.metochat.core.designsystem.component.rememberMetoModalBottomSheetState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.retention_hidden_description
import com.metoly.metochat.feature.profile.impl.resources.retention_hidden_label
import com.metoly.metochat.feature.profile.impl.resources.retention_storage_description
import com.metoly.metochat.feature.profile.impl.resources.retention_storage_label
import com.metoly.metochat.feature.profile.impl.resources.retention_subtitle
import com.metoly.metochat.feature.profile.impl.resources.retention_title
import com.metoly.metochat.feature.profile.impl.resources.retention_tombstones_description
import com.metoly.metochat.feature.profile.impl.resources.retention_tombstones_label
import org.jetbrains.compose.resources.stringResource

/** Explains server-managed cleanup; it does not expose a global maintenance action to an account. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfileRetentionSheet(onDismiss: () -> Unit) {
    MetoGlassModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberMetoModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        ProfileRetentionSheetContent(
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
internal fun ProfileRetentionSheetContent(modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
        ProfileSheetHeader(
            title = stringResource(Res.string.retention_title),
            subtitle = stringResource(Res.string.retention_subtitle),
        )
        Spacer(Modifier.height(MetoSpacing.xs))
        MetoSettingTile(
            title = stringResource(Res.string.retention_tombstones_label),
            supportingText = stringResource(Res.string.retention_tombstones_description),
            icon = MetoIcons.Delete,
            tint = MetoSettingColors.Storage,
        )
        MetoSettingTile(
            title = stringResource(Res.string.retention_hidden_label),
            supportingText = stringResource(Res.string.retention_hidden_description),
            icon = MetoIcons.VisibilityOff,
            tint = MetoSettingColors.Storage,
        )
        MetoSettingTile(
            title = stringResource(Res.string.retention_storage_label),
            supportingText = stringResource(Res.string.retention_storage_description),
            icon = MetoIcons.Storage,
            tint = MetoSettingColors.Storage,
        )
        Spacer(Modifier.height(MetoSpacing.lg))
    }
}
