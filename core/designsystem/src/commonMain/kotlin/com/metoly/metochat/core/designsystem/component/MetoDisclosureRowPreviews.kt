@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

@Preview
@Composable
private fun MetoDisclosureRowLightPreview() {
    MetoChatTheme(darkTheme = false) {
        MetoDisclosureRowPreviewContent()
    }
}

@Preview
@Composable
private fun MetoDisclosureRowDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        MetoDisclosureRowPreviewContent()
    }
}

/** The profile tab's settings: one tile per subject, each lit in the subject's colour. */
@Composable
private fun MetoDisclosureRowPreviewContent(modifier: Modifier = Modifier) {
    Surface(modifier = modifier) {
        Column(
            modifier = Modifier.padding(MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            MetoDisclosureRow(
                title = "Profile information",
                onClick = {},
                icon = MetoIcons.Badge,
                tint = MetoSettingColors.Profile,
                supportingText = "Name and username",
            )
            MetoDisclosureRow(
                title = "Bio",
                onClick = {},
                icon = MetoIcons.Notes,
                tint = MetoSettingColors.Bio,
                supportingText = "Coffee first, code second.",
            )
            MetoDisclosureRow(
                title = "Notifications",
                onClick = {},
                icon = MetoIcons.Notifications,
                tint = MetoSettingColors.Notifications,
            )
            MetoDisclosureRow(
                title = "Storage and files",
                onClick = {},
                icon = MetoIcons.Storage,
                tint = MetoSettingColors.Storage,
                supportingText = "Not available offline",
                enabled = false,
            )
        }
    }
}
