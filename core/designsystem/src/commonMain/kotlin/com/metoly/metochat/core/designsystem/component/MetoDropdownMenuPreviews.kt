@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

@Preview(name = "Dropdown menu — Light")
@Composable
private fun MetoDropdownMenuLightPreview() {
    MetoChatTheme(darkTheme = false) {
        MetoDropdownMenuPreviewContent()
    }
}

@Preview(name = "Dropdown menu — Dark")
@Composable
private fun MetoDropdownMenuDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        MetoDropdownMenuPreviewContent()
    }
}

/**
 * A menu as it looks once open: a header pill over labelled pills, one of them explained by a
 * second line and one disabled, the way the message menu draws them.
 */
@Composable
private fun MetoDropdownMenuPreviewContent() {
    val items = listOf(
        MenuItem(
            labelRes = null,
            labelText = "Reply",
            icon = MetoIcons.Reply,
            isDestructive = false,
            enabled = true,
            supportingText = null,
            onClick = {},
        ),
        MenuItem(
            labelRes = null,
            labelText = "Copy",
            icon = MetoIcons.ContentCopy,
            isDestructive = false,
            enabled = true,
            supportingText = null,
            onClick = {},
        ),
        MenuItem(
            labelRes = null,
            labelText = "Edit",
            icon = MetoIcons.Edit,
            isDestructive = false,
            enabled = false,
            supportingText = null,
            onClick = {},
        ),
        MenuItem(
            labelRes = null,
            labelText = "Delete",
            icon = MetoIcons.Delete,
            isDestructive = true,
            enabled = true,
            supportingText = null,
            onClick = {},
        ),
    )
    // A settled menu: the entrance positions are final.
    val progresses = remember(items.size + 1) { List(items.size + 1) { Animatable(1f) } }

    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(modifier = Modifier.padding(MetoSpacing.lg)) {
            MetoDropdownMenuStack(
                items = items,
                header = {
                    Text(
                        text = "Quick reactions",
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(MetoSpacing.md),
                    )
                },
                progresses = progresses,
                enabled = true,
                enterShiftPx = 0f,
                transformOrigin = { TransformOrigin(0.5f, 0f) },
                onItemClick = {},
                maxWidth = 344.dp,
            )
        }
    }
}
