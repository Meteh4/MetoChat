@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

@Preview
@Composable
private fun MetoRadioButtonLightPreview() {
    MetoChatTheme(darkTheme = false) {
        MetoRadioButtonPreviewContent()
    }
}

@Preview
@Composable
private fun MetoRadioButtonDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        MetoRadioButtonPreviewContent()
    }
}

/** Every radio button state on one surface, plus a working two-option group. */
@Composable
private fun MetoRadioButtonPreviewContent(modifier: Modifier = Modifier) {
    var selectedOption by remember { mutableIntStateOf(0) }
    Surface(modifier = modifier) {
        Column(
            modifier = Modifier.padding(MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.md),
        ) {
            Column(modifier = Modifier.selectableGroup()) {
                MetoRadioButtonPreviewRow(label = "Option A") {
                    MetoRadioButton(
                        selected = selectedOption == 0,
                        onClick = { selectedOption = 0 },
                    )
                }
                MetoRadioButtonPreviewRow(label = "Option B") {
                    MetoRadioButton(
                        selected = selectedOption == 1,
                        onClick = { selectedOption = 1 },
                    )
                }
            }
            MetoRadioButtonPreviewRow(label = "Selected") {
                MetoRadioButton(selected = true, onClick = {})
            }
            MetoRadioButtonPreviewRow(label = "Unselected") {
                MetoRadioButton(selected = false, onClick = {})
            }
            MetoRadioButtonPreviewRow(label = "Selected, disabled") {
                MetoRadioButton(selected = true, onClick = {}, enabled = false)
            }
            MetoRadioButtonPreviewRow(label = "Unselected, disabled") {
                MetoRadioButton(selected = false, onClick = {}, enabled = false)
            }
            MetoRadioButtonPreviewRow(label = "Display only") {
                MetoRadioButton(selected = true, onClick = null)
            }
        }
    }
}

@Composable
private fun MetoRadioButtonPreviewRow(
    label: String,
    modifier: Modifier = Modifier,
    radioButton: @Composable () -> Unit,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
    ) {
        radioButton()
        Text(text = label)
    }
}
