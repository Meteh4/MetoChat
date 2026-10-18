@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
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

/**
 * The toggle in both live states and both disabled states. The first two hold their state with
 * `remember`, so tapping or dragging them in an interactive preview exercises the whole travel — the
 * indicator's slide, the disc dissolving into the lamp, the lamp's gathering and stretch and its
 * settling against the rim — exactly as a screen would drive it. The lamp is the glass's own backdrop
 * (R-COMP-44), so a preview shows the same glass a screen does wherever runtime shaders exist, and
 * the frosted fallback where they do not; neither needs anything from outside the component
 * (R-COMP-35).
 */
@Preview(name = "MetoGlassToggle light", showBackground = true)
@Composable
private fun MetoGlassToggleLightPreview() {
    MetoChatTheme(darkTheme = false) {
        MetoGlassTogglePreviewContent()
    }
}

@Preview(name = "MetoGlassToggle dark", showBackground = true)
@Composable
private fun MetoGlassToggleDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        MetoGlassTogglePreviewContent()
    }
}

@Composable
private fun MetoGlassTogglePreviewContent(modifier: Modifier = Modifier) {
    Surface(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(MetoSpacing.xl),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            var lit by remember { mutableStateOf(true) }
            var idle by remember { mutableStateOf(false) }
            MetoGlassToggle(checked = lit, onCheckedChange = { lit = it })
            MetoGlassToggle(checked = idle, onCheckedChange = { idle = it })
            MetoGlassToggle(checked = true, onCheckedChange = {}, enabled = false)
            MetoGlassToggle(checked = false, onCheckedChange = {}, enabled = false)
        }
    }
}
