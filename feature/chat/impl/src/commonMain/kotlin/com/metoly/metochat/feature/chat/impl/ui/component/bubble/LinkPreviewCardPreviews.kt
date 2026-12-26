@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.ui.model.LinkPreviewUi

private val SampleArticlePreview = LinkPreviewUi(
    url = "https://kotlinlang.org/docs/multiplatform.html",
    domain = "kotlinlang.org",
    siteName = "Kotlin Documentation",
    title = "Kotlin Multiplatform — Share code across Android, iOS, and Desktop",
    description = "Reuse business logic and Compose Multiplatform UI while keeping full native access.",
)

private val SampleMinimalPreview = LinkPreviewUi(
    url = "https://en.wikipedia.org/wiki/Server-side_request_forgery",
    domain = "en.wikipedia.org",
    title = "Server-side request forgery - Wikipedia",
    description = null,
)

private val SampleSpotifyTrackPreview = LinkPreviewUi(
    url = "https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC",
    domain = "open.spotify.com",
    siteName = "Spotify",
    title = "Tame Impala — Loser",
    description = "Song · Tame Impala · 2025",
)

@Preview(name = "Link Preview Cards — Light")
@Composable
private fun LinkPreviewCardLightPreview() {
    MetoChatTheme(darkTheme = false) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier.padding(MetoSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(MetoSpacing.md),
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = MaterialTheme.shapes.extraLarge,
                ) {
                    LinkPreviewCard(
                        preview = SampleArticlePreview,
                        enabled = true,
                        onOpen = {},
                        modifier = Modifier.padding(MetoSpacing.sm),
                    )
                }
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = MaterialTheme.shapes.extraLarge,
                ) {
                    LinkPreviewCard(
                        preview = SampleMinimalPreview,
                        enabled = true,
                        onOpen = {},
                        modifier = Modifier.padding(MetoSpacing.sm),
                    )
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = MaterialTheme.shapes.extraLarge,
                ) {
                    LinkPreviewCard(
                        preview = SampleSpotifyTrackPreview,
                        enabled = true,
                        onOpen = {},
                        modifier = Modifier.padding(MetoSpacing.sm),
                    )
                }
            }
        }
    }
}

@Preview(name = "Link Preview Cards — Dark")
@Composable
private fun LinkPreviewCardDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier.padding(MetoSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(MetoSpacing.md),
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = MaterialTheme.shapes.extraLarge,
                ) {
                    LinkPreviewCard(
                        preview = SampleArticlePreview,
                        enabled = true,
                        onOpen = {},
                        modifier = Modifier.padding(MetoSpacing.sm),
                    )
                }
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = MaterialTheme.shapes.extraLarge,
                ) {
                    LinkPreviewCard(
                        preview = SampleMinimalPreview,
                        enabled = false,
                        onOpen = {},
                        modifier = Modifier.padding(MetoSpacing.sm),
                    )
                }
            }
        }
    }
}

@Preview(name = "Link Preview Card — Interactive Press")
@Composable
private fun LinkPreviewCardInteractivePreview() {
    var openCount by remember { mutableIntStateOf(0) }
    MetoChatTheme(darkTheme = true) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier.padding(MetoSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            ) {
                Text(
                    text = "Opened $openCount time(s)",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                LinkPreviewCard(
                    preview = SampleArticlePreview,
                    enabled = true,
                    onOpen = { openCount++ },
                )
            }
        }
    }
}
