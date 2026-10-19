@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

@Preview
@Composable
private fun MetoCheckboxLightPreview() {
    MetoChatTheme(darkTheme = false) {
        MetoCheckboxPreviewContent()
    }
}

@Preview
@Composable
private fun MetoCheckboxDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        MetoCheckboxPreviewContent()
    }
}

/** Every checkbox state on one surface: interactive, checked, unchecked and disabled. */
@Composable
private fun MetoCheckboxPreviewContent(modifier: Modifier = Modifier) {
    var interactiveChecked by remember { mutableStateOf(true) }
    Surface(modifier = modifier) {
        Column(
            modifier = Modifier.padding(MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.md),
        ) {
            MetoCheckboxPreviewRow(label = "Interactive") {
                MetoCheckbox(
                    checked = interactiveChecked,
                    onCheckedChange = { interactiveChecked = it },
                )
            }
            MetoCheckboxPreviewRow(label = "Checked") {
                MetoCheckbox(checked = true, onCheckedChange = {})
            }
            MetoCheckboxPreviewRow(label = "Unchecked") {
                MetoCheckbox(checked = false, onCheckedChange = {})
            }
            MetoCheckboxPreviewRow(label = "Checked, disabled") {
                MetoCheckbox(checked = true, onCheckedChange = {}, enabled = false)
            }
            MetoCheckboxPreviewRow(label = "Unchecked, disabled") {
                MetoCheckbox(checked = false, onCheckedChange = {}, enabled = false)
            }
            MetoCheckboxPreviewRow(label = "Display only") {
                MetoCheckbox(checked = true, onCheckedChange = null)
            }
        }
    }
}

@Composable
private fun MetoCheckboxPreviewRow(
    label: String,
    modifier: Modifier = Modifier,
    checkbox: @Composable () -> Unit,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
    ) {
        checkbox()
        Text(text = label)
    }
}
