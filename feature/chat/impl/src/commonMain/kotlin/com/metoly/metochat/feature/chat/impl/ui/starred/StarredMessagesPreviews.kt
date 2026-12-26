@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.starred

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.ui.time.DateLabel
import kotlin.time.Instant
import kotlinx.collections.immutable.persistentListOf

private val PreviewItems = persistentListOf(
    StarredMessageUi(
        messageId = "1",
        conversationId = "c1",
        text = "See you at the harbour at 18:00.",
        sentAt = Instant.parse("2026-10-10T15:05:00Z"),
        kind = StarredMessageKind.Text,
        conversationTitle = "Alex Rivera",
        day = DateLabel.Today,
        time = "18:05",
    ),
    StarredMessageUi(
        messageId = "2",
        conversationId = "c2",
        text = "Q4_Architecture_Review.pdf",
        sentAt = Instant.parse("2026-10-09T09:30:00Z"),
        kind = StarredMessageKind.Document,
        detail = "2.4 MB",
        conversationTitle = "Product Engineering",
        isGroup = true,
        senderName = "Sam Lee",
        day = DateLabel.Yesterday,
        time = "12:30",
    ),
    StarredMessageUi(
        messageId = "3",
        conversationId = "c1",
        text = null,
        sentAt = Instant.parse("2026-10-08T20:15:00Z"),
        kind = StarredMessageKind.Voice,
        detail = "0:42",
        conversationTitle = "Alex Rivera",
        isOwnMessage = true,
        day = DateLabel.Text("8 October"),
        time = "23:15",
    ),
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
