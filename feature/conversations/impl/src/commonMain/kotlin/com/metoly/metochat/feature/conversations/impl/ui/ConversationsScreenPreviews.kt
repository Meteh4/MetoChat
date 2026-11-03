@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.conversations.impl.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.ui.time.DateLabel
import com.metoly.metochat.feature.conversations.impl.ui.model.ConversationItemUi
import com.metoly.metochat.feature.conversations.impl.ui.model.ConversationListFilter
import com.metoly.metochat.feature.conversations.impl.ui.model.LastMessageUi
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentList

private val PreviewConversations = persistentListOf(
    ConversationItemUi(
        id = "1",
        peerId = "jane",
        nickname = "@jane",
        fullName = "Jane Doe",
        avatarUrl = null,
        isOnline = true,
        lastMessage = LastMessageUi(kind = MessageKind.Text, text = "See you at the café at 3!"),
        timestamp = DateLabel.Text("14:05"),
        unreadBadge = "2",
        isPinned = true,
    ),
    ConversationItemUi(
        id = "2",
        peerId = "marcus",
        nickname = "@marcus",
        fullName = "Marcus Vance",
        avatarUrl = null,
        isOnline = false,
        lastMessage = LastMessageUi(kind = MessageKind.Audio, text = "", detail = "0:07"),
        isLastMessageMine = true,
        timestamp = DateLabel.Yesterday,
    ),
    ConversationItemUi(
        id = "3",
        peerId = "alex",
        nickname = "@alex_k",
        fullName = null,
        avatarUrl = null,
        isOnline = true,
        lastMessage = LastMessageUi(kind = MessageKind.MultiImage, text = "", attachmentCount = 3),
        timestamp = DateLabel.Text("Mon"),
    ),
    ConversationItemUi(
        id = "4",
        peerId = "claire",
        nickname = "@claire",
        fullName = "Claire Bennett",
        avatarUrl = null,
        isOnline = false,
        lastMessage = LastMessageUi(kind = MessageKind.Document, text = "", detail = "Invoice-October.pdf"),
        timestamp = DateLabel.Text("5 Oct"),
    ),
)

@Composable
private fun ConversationsPreview(state: ConversationsUiState, darkTheme: Boolean) {
    MetoChatTheme(darkTheme = darkTheme) {
        ConversationsScreen(
            state = state,
            toastState = MetoToastState(),
            onConversationClick = {},
            onAddFriendClick = {},
            onCreateChatClick = {},
            onAction = {},
        )
    }
}

@Preview
@Composable
private fun ConversationsLoadedLightPreview() {
    ConversationsPreview(ConversationsUiState(isLoading = false, conversations = PreviewConversations), darkTheme = false)
}

@Preview
@Composable
private fun ConversationsLoadedDarkPreview() {
    ConversationsPreview(ConversationsUiState(isLoading = false, conversations = PreviewConversations), darkTheme = true)
}

@Preview
@Composable
private fun ConversationsArchivePreview() {
    ConversationsPreview(
        ConversationsUiState(
            isLoading = false,
            conversations = PreviewConversations.map { it.copy(isArchived = true) }.toPersistentList(),
            filter = ConversationListFilter.Archived,
        ),
        darkTheme = false,
    )
}

@Preview
@Composable
private fun ConversationsEmptyArchivePreview() {
    ConversationsPreview(
        ConversationsUiState(isLoading = false, filter = ConversationListFilter.Archived),
        darkTheme = true,
    )
}

@Preview
@Composable
private fun ConversationsLoadingPreview() {
    ConversationsPreview(ConversationsUiState(isLoading = true), darkTheme = true)
}

@Preview(name = "Chats welcome — light")
@Composable
private fun ConversationsEmptyPreview() {
    ConversationsPreview(ConversationsUiState(isLoading = false, isListLoaded = true), darkTheme = false)
}

@Preview(name = "Chats welcome — dark")
@Composable
private fun ConversationsEmptyDarkPreview() {
    ConversationsPreview(ConversationsUiState(isLoading = false, isListLoaded = true), darkTheme = true)
}

@Preview(name = "Chats welcome — compact", widthDp = 320, heightDp = 568)
@Composable
private fun ConversationsEmptyCompactPreview() {
    ConversationsPreview(ConversationsUiState(isLoading = false, isListLoaded = true), darkTheme = false)
}

@Preview(name = "Chats without local data — offline")
@Composable
private fun ConversationsOfflineEmptyPreview() {
    ConversationsPreview(ConversationsUiState(isLoading = false, isOffline = true), darkTheme = false)
}

@Preview
@Composable
private fun ConversationsSearchingPreview() {
    ConversationsPreview(
        ConversationsUiState(isLoading = false, conversations = PreviewConversations, query = "ma", isSearchOpen = true),
        darkTheme = false,
    )
}

@Preview
@Composable
private fun ConversationsNoMatchPreview() {
    ConversationsPreview(
        ConversationsUiState(isLoading = false, query = "zzz", isSearchOpen = true),
        darkTheme = true,
    )
}

/** A search the server could not answer: says so, with a retry — not the "no chats found" face. */
@Preview
@Composable
private fun ConversationsSearchFailedPreview() {
    ConversationsPreview(
        ConversationsUiState(isLoading = false, query = "ma", isSearchOpen = true, isSearchFailed = true),
        darkTheme = false,
    )
}

@Preview
@Composable
private fun ConversationsUnreadFilterPreview() {
    ConversationsPreview(
        ConversationsUiState(isLoading = false, conversations = PreviewConversations, filter = ConversationListFilter.Unread),
        darkTheme = false,
    )
}
