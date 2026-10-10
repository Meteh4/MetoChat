package com.metoly.metochat.feature.chat.impl.ui.starred

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import kotlinx.collections.immutable.persistentListOf
import kotlin.time.Instant

private val PreviewItems = persistentListOf(
    StarredMessageUi("1", "c1", "See you at the harbour at 18:00.", Instant.parse("2026-10-10T15:05:00Z")),
    StarredMessageUi("2", "c2", "The address for the invoice is in the attachment.", Instant.parse("2026-10-09T09:30:00Z")),
    StarredMessageUi("3", "c1", null, Instant.parse("2026-10-08T20:15:00Z")),
)

@Preview
@Composable
private fun StarredMessagesLightPreview() {
    StarredPreview(StarredMessagesUi(items = PreviewItems, isLoading = false), darkTheme = false)
}

@Preview
@Composable
private fun StarredMessagesDarkPreview() {
    StarredPreview(StarredMessagesUi(items = PreviewItems, isLoading = false), darkTheme = true)
}

@Preview
@Composable
private fun StarredMessagesEmptyPreview() {
    StarredPreview(StarredMessagesUi(isLoading = false))
}

@Composable
private fun StarredPreview(state: StarredMessagesUi, darkTheme: Boolean = false) {
    MetoChatTheme(darkTheme = darkTheme) {
        StarredMessagesScreen(state = state, onAction = {}, onBack = {}, onOpenConversation = {})
    }
}
