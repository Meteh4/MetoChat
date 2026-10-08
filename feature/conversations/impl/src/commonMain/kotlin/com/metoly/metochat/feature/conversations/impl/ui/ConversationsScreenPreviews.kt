package com.metoly.metochat.feature.conversations.impl.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.ui.time.DateLabel
import com.metoly.metochat.feature.conversations.impl.ui.model.ConversationItemUi
import kotlinx.collections.immutable.persistentListOf

private val PreviewConversations = persistentListOf(
    ConversationItemUi(
        id = "1",
        nickname = "@jane",
        fullName = "Jane Doe",
        avatarUrl = null,
        isOnline = true,
        lastMessage = "See you at the café at 3!",
        timestamp = DateLabel.Text("14:05"),
        unreadBadge = "2",
    ),
    ConversationItemUi(
        id = "2",
        nickname = "@mehmet",
        fullName = "Mehmet Yılmaz",
        avatarUrl = null,
        isOnline = false,
        lastMessage = "Thanks, talk soon",
        isLastMessageMine = true,
        timestamp = DateLabel.Yesterday,
    ),
    ConversationItemUi(
        id = "3",
        nickname = "@alex_k",
        fullName = null,
        avatarUrl = null,
        isOnline = true,
        timestamp = DateLabel.Text("Mon"),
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
private fun ConversationsLoadingPreview() {
    ConversationsPreview(ConversationsUiState(isLoading = true), darkTheme = true)
}

@Preview
@Composable
private fun ConversationsEmptyPreview() {
    ConversationsPreview(ConversationsUiState(isLoading = false), darkTheme = false)
}
