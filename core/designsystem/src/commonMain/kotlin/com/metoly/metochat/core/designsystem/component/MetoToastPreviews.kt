@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

@Preview
@Composable
private fun MetoToastLightPreview() {
    MetoChatTheme(darkTheme = false) {
        MetoToastPreviewContent()
    }
}

@Preview
@Composable
private fun MetoToastDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        MetoToastPreviewContent()
    }
}

/**
 * The three kinds of toast above content they would float over.
 *
 * A preview is a still, and [MetoToastHost] draws a pill only while a message is queued, so the
 * pills are drawn directly. The backdrop is arranged the way a screen arranges it (R-COMP-42/43):
 * the content is captured first, and the glass above reads it as the hosting layer's backdrop.
 */
@Composable
private fun MetoToastPreviewContent(modifier: Modifier = Modifier) {
    val backdrop = rememberMetoBackdropState()

    Box(modifier = modifier.fillMaxSize()) {
        Box(modifier = Modifier.fillMaxSize().metoBackdropSource(backdrop)) {
            PreviewConversation()
        }
        CompositionLocalProvider(LocalMetoBackdropState provides backdrop) {
            Column(
                modifier = Modifier.align(Alignment.BottomCenter).padding(MetoSpacing.lg),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            ) {
                MetoToastPill(text = "Message copied", kind = MetoToastKind.Info)
                MetoToastPill(text = "Saved to your device", kind = MetoToastKind.Success)
                MetoToastPill(text = "The file could not be sent", kind = MetoToastKind.Error)
            }
        }
    }
}

/** Stand-in content for the glass to blur: a column of alternating bubbles over the background. */
@Composable
private fun PreviewConversation(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.large

    Column(
        modifier = modifier.fillMaxSize().background(colors.background).padding(MetoSpacing.md),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        PREVIEW_BUBBLES.forEach { (fraction, isMine) ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = if (isMine) Arrangement.End else Arrangement.Start,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .height(MetoSpacing.xxl)
                        .clip(shape)
                        .background(if (isMine) colors.primaryContainer else colors.surfaceVariant),
                )
            }
        }
    }
}

/** Widths of the stand-in bubbles and whose side each sits on. */
private val PREVIEW_BUBBLES = listOf(
    0.7f to false,
    0.45f to true,
    0.8f to false,
    0.35f to true,
    0.65f to false,
    0.5f to true,
)
