@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

/**
 * [MetoRangeSlider] in both its pill-track and media-strip modes, interactive, over-limit and
 * disabled, in light and dark themes (R-COMP-33, R-COMP-34, R-COMP-35).
 */
@Preview(name = "MetoRangeSlider light", showBackground = true)
@Composable
private fun MetoRangeSliderLightPreview() {
    MetoChatTheme(darkTheme = false) {
        MetoRangeSliderPreviewContent()
    }
}

@Preview(name = "MetoRangeSlider dark", showBackground = true)
@Composable
private fun MetoRangeSliderDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        MetoRangeSliderPreviewContent()
    }
}

@Composable
private fun MetoRangeSliderPreviewContent(modifier: Modifier = Modifier) {
    Surface(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(MetoSpacing.xl),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.lg),
        ) {
            var trimRange by remember { mutableStateOf(6f..22f) }
            var playhead by remember { mutableFloatStateOf(0.35f) }
            var activeThumb by remember { mutableStateOf<MetoRangeActiveThumb?>(null) }
            var pillRange by remember { mutableStateOf(0.2f..0.75f) }

            Text(
                text = "Media trim strip (${activeThumb?.name ?: "Idle"})",
                style = MaterialTheme.typography.labelMedium,
            )
            MetoRangeSlider(
                value = trimRange,
                onValueChange = { trimRange = it },
                valueRange = 0f..30f,
                minSpan = 1f,
                playhead = { playhead },
                onPlayheadChange = { playhead = it },
                onValueChangeFinished = {},
                onActiveThumbChange = { activeThumb = it },
            ) {
                PreviewFilmstrip()
            }

            MetoRangeSlider(
                value = pillRange,
                onValueChange = { pillRange = it },
                minSpan = 0.1f,
            )

            MetoRangeSlider(
                value = 0.15f..0.85f,
                onValueChange = {},
                colors = MetoSliderDefaults.colors(
                    coreColor = MaterialTheme.colorScheme.error,
                    glowColor = MaterialTheme.colorScheme.errorContainer,
                ),
            ) {
                PreviewFilmstrip()
            }

            MetoRangeSlider(
                value = 0.25f..0.75f,
                onValueChange = {},
                enabled = false,
            )
        }
    }
}

@Composable
private fun PreviewFilmstrip() {
    val even = MaterialTheme.colorScheme.surfaceContainerHigh
    val odd = MaterialTheme.colorScheme.surfaceContainerHighest
    Row(modifier = Modifier.fillMaxSize()) {
        repeat(8) { index ->
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(if (index % 2 == 0) even else odd),
            )
        }
    }
}
