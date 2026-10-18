@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

/**
 * The slider live, at both ends of its range, in another colour and disabled. The first two hold
 * their value with `remember`, so tapping or dragging them in an interactive preview exercises the
 * whole behaviour — the thumb gliding to the finger and turning into the lens, the beam following
 * it, the spring on release — exactly as a screen would drive it. The light and the track are the
 * slider's own backdrops (R-COMP-42), so a preview shows the same glass a screen does wherever
 * runtime shaders exist, and the frosted fallback where they do not; nothing comes from outside the
 * component (R-COMP-35).
 */
@Preview(name = "MetoSlider light", showBackground = true)
@Composable
private fun MetoSliderLightPreview() {
    MetoChatTheme(darkTheme = false) {
        MetoSliderPreviewContent()
    }
}

@Preview(name = "MetoSlider dark", showBackground = true)
@Composable
private fun MetoSliderDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        MetoSliderPreviewContent()
    }
}

@Composable
private fun MetoSliderPreviewContent(modifier: Modifier = Modifier) {
    Surface(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(MetoSpacing.xl),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.lg),
        ) {
            var level by remember { mutableFloatStateOf(0.35f) }
            var seconds by remember { mutableFloatStateOf(72f) }
            MetoSlider(value = level, onValueChange = { level = it })
            MetoSlider(
                value = seconds,
                onValueChange = { seconds = it },
                valueRange = 0f..180f,
                colors = MetoSliderDefaults.colors(
                    coreColor = MaterialTheme.colorScheme.tertiary,
                    glowColor = MaterialTheme.colorScheme.tertiaryContainer,
                ),
            )
            MetoSlider(value = 0f, onValueChange = {})
            MetoSlider(value = 1f, onValueChange = {})
            MetoSlider(value = 0.6f, onValueChange = {}, enabled = false)
        }
    }
}
