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
import com.metoly.metochat.core.designsystem.component.rememberMetoModalBottomSheetState
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.profile_notifications_sheet_subtitle
import com.metoly.metochat.feature.profile.impl.resources.profile_notifications_title
import org.jetbrains.compose.resources.stringResource

/**
 * The notification settings (ADR 0013) in a glass sheet, exactly as they were on the screen: the
 * switches the server stores and the permission this device gives. A switch on its way to the
 * server does not hold the sheet — the settings mirror what the server confirmed either way.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfileNotificationsSheet(
    settings: NotificationSettingsUiState,
    onAction: (ProfileAction) -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenNotificationSettings: (() -> Unit)?,
    canPromptForNotifications: Boolean,
) {
    val sheetState = rememberMetoModalBottomSheetState(skipPartiallyExpanded = true)
    MetoGlassModalBottomSheet(
        onDismissRequest = { onAction(ProfileAction.SheetDismissed) },
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = MetoSpacing.formMaxWidth)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            ProfileSheetHeader(
                title = stringResource(Res.string.profile_notifications_title),
                subtitle = stringResource(Res.string.profile_notifications_sheet_subtitle),
            )
            NotificationSettingsSection(
                settings = settings,
                onAction = onAction,
                onRequestNotificationPermission = onRequestNotificationPermission,
                onOpenNotificationSettings = onOpenNotificationSettings,
                canPromptForNotifications = canPromptForNotifications,
            )
            Spacer(Modifier.height(MetoSpacing.lg))
        }
    }
}
