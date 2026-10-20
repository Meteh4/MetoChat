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
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

/**
 * The chip in every state: chosen and resting, with and without an icon, and disabled. A strip
 * holds one chosen chip; a preview shows both so the `primary` fill reads against the neutral
 * rest (R-COMP-54).
 */
@Preview(name = "MetoFilterChip light", showBackground = true)
@Composable
private fun MetoFilterChipLightPreview() {
    MetoChatTheme(darkTheme = false) {
        MetoFilterChipPreviewContent()
    }
}

@Preview(name = "MetoFilterChip dark", showBackground = true)
@Composable
private fun MetoFilterChipDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        MetoFilterChipPreviewContent()
    }
}

@Composable
private fun MetoFilterChipPreviewContent() {
    Surface {
        Column(modifier = Modifier.padding(MetoSpacing.lg), verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
            Row(horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs)) {
                MetoFilterChip(selected = true, onClick = {}) {
                    Text("All")
                }
                MetoFilterChip(selected = false, onClick = {}) {
                    Text("Unread")
                }
                MetoFilterChip(selected = false, onClick = {}) {
                    Text("Muted")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs)) {
                MetoFilterChip(selected = true, onClick = {}, icon = MetoIcons.PhotoLibrary) {
                    Text("Photos")
                }
                MetoFilterChip(selected = false, onClick = {}, icon = MetoIcons.Audiotrack) {
                    Text("Audio")
                }
                MetoFilterChip(selected = false, onClick = {}, enabled = false) {
                    Text("Disabled")
                }
            }
        }
    }
}
