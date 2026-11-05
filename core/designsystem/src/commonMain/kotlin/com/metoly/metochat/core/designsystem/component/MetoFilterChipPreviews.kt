@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

/** Light/dark and interactive previews of default chips and a section-accented selection. */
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
    var selected by remember { mutableIntStateOf(0) }
    Surface {
        Column(
            modifier = Modifier.padding(MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            Text(text = "Tap to move the selection", style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs)) {
                PREVIEW_FILTERS.forEachIndexed { index, label ->
                    MetoFilterChip(selected = index == selected, onClick = { selected = index }) {
                        Text(label)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs)) {
                MetoFilterChip(selected = true, onClick = {}, icon = MetoIcons.PhotoLibrary) {
                    Text("Photos")
                }
                MetoFilterChip(selected = false, onClick = {}, icon = MetoIcons.Audiotrack) {
                    Text("Audio")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs)) {
                val sectionColors = MetoFilterChipDefaults.colors(
                    selectedColor = MetoSettingColors.Storage,
                    selectedContentColor = lerp(MetoSettingColors.Storage, MaterialTheme.colorScheme.onSurface, 0.55f),
                )
                MetoFilterChip(selected = true, onClick = {}, colors = sectionColors, icon = MetoIcons.Storage) {
                    Text("Storage")
                }
                MetoFilterChip(selected = false, onClick = {}, colors = sectionColors) {
                    Text("All")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs)) {
                MetoFilterChip(
                    selected = true,
                    onClick = {},
                    semanticsLabel = "Archive, 128 unread messages",
                ) {
                    Text("Archive")
                    Text(text = "99+", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                }
                MetoFilterChip(selected = false, onClick = {}, enabled = false) {
                    Text("Disabled")
                }
                MetoFilterChip(selected = true, onClick = {}, enabled = false) {
                    Text("Disabled selected")
                }
            }
        }
    }
}

private val PREVIEW_FILTERS = listOf("All", "Unread", "Muted")
