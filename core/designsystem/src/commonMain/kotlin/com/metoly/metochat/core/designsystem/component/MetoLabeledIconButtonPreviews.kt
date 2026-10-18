@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoAttachmentColors
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

@Preview
@Composable
private fun MetoLabeledIconButtonLightPreview() {
    MetoChatTheme(darkTheme = false) {
        MetoLabeledIconButtonPreviewContent()
    }
}

@Preview
@Composable
private fun MetoLabeledIconButtonDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        MetoLabeledIconButtonPreviewContent()
    }
}

/** A row of choices lit in their own colour, as the composer's attach menu shows them. */
@Composable
private fun MetoLabeledIconButtonPreviewContent(modifier: Modifier = Modifier) {
    Surface(modifier = modifier) {
        Column(
            modifier = Modifier.padding(MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.md),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
                MetoLabeledIconButton(
                    icon = MetoIcons.Image,
                    label = "Media",
                    tint = MetoAttachmentColors.Gallery,
                    onClick = {},
                )
                MetoLabeledIconButton(
                    icon = MetoIcons.PhotoCamera,
                    label = "Camera",
                    tint = MetoAttachmentColors.Camera,
                    onClick = {},
                )
                MetoLabeledIconButton(
                    icon = MetoIcons.Description,
                    label = "Document",
                    tint = MetoAttachmentColors.Document,
                    onClick = {},
                )
            }
            Text(text = "Disabled", modifier = Modifier.padding(start = MetoSpacing.xs))
            MetoLabeledIconButton(
                icon = MetoIcons.Audiotrack,
                label = "Audio",
                tint = MetoAttachmentColors.Audio,
                onClick = {},
                enabled = false,
            )
        }
    }
}
