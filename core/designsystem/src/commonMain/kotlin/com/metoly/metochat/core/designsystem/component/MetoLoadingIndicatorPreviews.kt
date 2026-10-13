package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

@Preview
@Composable
private fun MetoLoadingIndicatorLightPreview() {
    MetoChatTheme(darkTheme = false) {
        MetoLoadingIndicatorPreviewContent()
    }
}

@Preview
@Composable
private fun MetoLoadingIndicatorDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        MetoLoadingIndicatorPreviewContent()
    }
}

@Preview
@Composable
private fun MetoLoadingScreenLightPreview() {
    MetoChatTheme(darkTheme = false) {
        MetoLoadingScreen(label = "Restoring your session")
    }
}

@Preview
@Composable
private fun MetoLoadingScreenDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        MetoLoadingScreen(label = "Restoring your session")
    }
}

/**
 * The live indicator, and under it the moments its cycle passes through. A preview is a still, so
 * the morph is shown frozen at evenly spaced points of one loop — a filmstrip of the animation.
 */
@Composable
private fun MetoLoadingIndicatorPreviewContent(modifier: Modifier = Modifier) {
    Surface(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(MetoSpacing.xl),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            MetoLoadingIndicator(label = "Restoring your session")
            Row(
                horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(MORPH_MOMENTS) { index ->
                    MetoMorphMoment(progress = index.toFloat() / MORPH_MOMENTS)
                }
            }
        }
    }
}

/** One frozen moment of the cycle, drawn by the same helper the live indicator draws with. */
@Composable
private fun MetoMorphMoment(progress: Float, modifier: Modifier = Modifier) {
    val colors = MetoLoadingIndicatorDefaults.colors()
    val path = remember { Path() }
    Box(
        modifier = modifier
            .size(MetoSpacing.xxxl)
            .drawBehind {
                drawMorphShape(
                    path = path,
                    frame = morphFrameAt(progress),
                    color = colors.indicatorColor,
                    intensity = LIGHT_PRESSED_INTENSITY,
                )
            },
    )
}

/** How many stills of the loop the filmstrip shows. */
private const val MORPH_MOMENTS = 8
