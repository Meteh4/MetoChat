@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media.gallery

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import kotlinx.collections.immutable.persistentListOf

private val PreviewMedia = ConversationMediaUi(
    isLoaded = true,
    months = persistentListOf(
        MediaMonthUi(
            label = "October 2026",
            items = persistentListOf(
                GalleryItemUi("one", 0, null, isVideo = false, durationLabel = null),
                GalleryItemUi("two", 0, null, isVideo = true, durationLabel = "0:42"),
                GalleryItemUi("three", 0, null, isVideo = false, durationLabel = null),
            ),
        ),
    ),
)

@Preview
@Composable
private fun MediaLightPreview() { MediaPreview(PreviewMedia, darkTheme = false) }

@Preview
@Composable
private fun MediaDarkPreview() { MediaPreview(PreviewMedia, darkTheme = true) }

@Preview
@Composable
private fun MediaEmptyPreview() { MediaPreview(ConversationMediaUi(isLoaded = true)) }

@Preview
@Composable
private fun MediaErrorPreview() { MediaPreview(ConversationMediaUi(isLoaded = true, hasFailed = true)) }

@Composable
private fun MediaPreview(state: ConversationMediaUi, darkTheme: Boolean = false) {
    MetoChatTheme(darkTheme = darkTheme) {
        ConversationMediaScreen(state = state, onAction = {}, onBack = {}, onOpenItem = { _, _ -> })
    }
}
