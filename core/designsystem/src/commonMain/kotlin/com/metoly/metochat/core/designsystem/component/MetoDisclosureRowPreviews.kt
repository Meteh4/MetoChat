package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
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

/** A settings group as the profile screen stacks it: rows in one glass card, divided. */
@Composable
private fun MetoDisclosureRowPreviewContent(modifier: Modifier = Modifier) {
    Surface(modifier = modifier) {
        MetoGlassSurface(modifier = Modifier.padding(MetoSpacing.lg)) {
            Column {
                MetoDisclosureRow(
                    title = "Profile information",
                    onClick = {},
                    icon = MetoIcons.Badge,
                    supportingText = "Name and username",
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                MetoDisclosureRow(
                    title = "Bio",
                    onClick = {},
                    icon = MetoIcons.Notes,
                    supportingText = "Coffee first, code second.",
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                MetoDisclosureRow(
                    title = "Notifications",
                    onClick = {},
                    icon = MetoIcons.Notifications,
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                MetoDisclosureRow(
                    title = "Storage",
                    onClick = {},
                    icon = MetoIcons.Storage,
                    supportingText = "Not available offline",
                    enabled = false,
                )
            }
        }
    }
}
