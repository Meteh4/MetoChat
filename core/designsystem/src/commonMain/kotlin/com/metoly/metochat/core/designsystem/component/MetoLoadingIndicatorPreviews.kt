@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.theme.MetoBorder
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
 * the loop is shown frozen at evenly spaced points — a filmstrip of the animation: one row for a
 * whole cycle, and one for the turn of a single morph, where the overshoot and its rebound are what
 * there is to see.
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
            PreviewFilmstrip(caption = "One cycle") {
                repeat(MORPH_MOMENTS) { index ->
                    MetoMorphMoment(progress = index.toFloat() / MORPH_MOMENTS)
                }
            }
            // One morph step on its own: the shape whips past its turn and settles back into it.
            PreviewFilmstrip(caption = "One morph's turn") {
                BOUNCE_MOMENTS.forEach { fraction ->
                    MetoMorphMoment(progress = fraction / MetoMorphCycle.size)
                }
            }
        }
    }
}

/** A row of frozen moments with a caption under it. */
@Composable
private fun PreviewFilmstrip(
    caption: String,
    modifier: Modifier = Modifier,
    moments: @Composable RowScope.() -> Unit,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
            content = moments,
        )
        Text(text = caption, style = MaterialTheme.typography.labelSmall)
    }
}

/** One frozen moment of the cycle inside its glass lens, drawn by the same helpers the live indicator uses. */
@Composable
private fun MetoMorphMoment(progress: Float, modifier: Modifier = Modifier) {
    val colors = MetoLoadingIndicatorDefaults.colors()
    val borderColor = MetoBorder.color
    val path = remember { Path() }
    val size = MetoSpacing.xxxl
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .drawWithContent {
                drawContent()
                drawGlassLensOverlay(
                    indicatorColor = colors.indicatorColor,
                    borderColor = borderColor,
                    intensity = LIGHT_PRESSED_INTENSITY,
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(size * PREVIEW_INNER_SHAPE_FRACTION)
                .graphicsLayer { rotationZ = morphTurnAt(progress) }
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
}

private const val PREVIEW_INNER_SHAPE_FRACTION = 0.74f

/** How many stills of the loop the filmstrip shows. */
private const val MORPH_MOMENTS = 8

/**
 * Stills of one morph step's turn, as fractions of it: the whip, the overshoot past the full turn
 * (around a third in), the rebound below it, and the settle.
 */
private val BOUNCE_MOMENTS = listOf(0.1f, 0.2f, 0.33f, 0.5f, 0.66f, 0.85f, 0.999f)
