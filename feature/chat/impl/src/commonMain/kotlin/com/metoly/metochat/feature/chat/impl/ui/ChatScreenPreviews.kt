package com.metoly.metochat.feature.chat.impl.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.ui.time.DateLabel
import com.metoly.metochat.feature.chat.impl.ui.model.ChatItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.ChatPeerUi
import com.metoly.metochat.feature.chat.impl.ui.model.DaySeparatorUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageStatusUi
import kotlinx.collections.immutable.persistentListOf

private val PreviewPeer = ChatPeerUi(title = "Jane Doe", handle = "@jane", avatarUrl = null)

private fun previewMessage(
    id: Int,
    text: String,
    isMine: Boolean,
    status: MessageStatusUi? = null,
    isFirstInGroup: Boolean = true,
    isLastInGroup: Boolean = true,
) = MessageItemUi(
    key = "preview:$id",
    clientId = "client-$id",
    text = text,
    time = "14:0$id",
    isMine = isMine,
    status = status,
    isFirstInGroup = isFirstInGroup,
    isLastInGroup = isLastInGroup,
)

// Newest first, like the real list.
private val PreviewItems = persistentListOf<ChatItemUi>(
    previewMessage(7, "This one did not go through", isMine = true, status = MessageStatusUi.Failed),
    previewMessage(6, "On my way 🚀", isMine = true, status = MessageStatusUi.Sending, isFirstInGroup = false),
    previewMessage(5, "Perfect, see you there!", isMine = true, status = MessageStatusUi.Seen, isLastInGroup = false),
    previewMessage(4, "How about the café at 3?", isMine = false),
    previewMessage(3, "Sure, where?", isMine = false, isFirstInGroup = false, isLastInGroup = false),
    previewMessage(2, "Hey! Want to grab a coffee today?", isMine = true, status = MessageStatusUi.Seen),
    DaySeparatorUi(key = "day:today", label = DateLabel.Today),
    previewMessage(1, "Good night 🌙", isMine = false),
    DaySeparatorUi(key = "day:monday", label = DateLabel.Text("Monday, 5 October")),
)

@Composable
private fun ChatPreview(state: ChatUiState, darkTheme: Boolean) {
    MetoChatTheme(darkTheme = darkTheme) {
        ChatScreen(state = state, toastState = MetoToastState(), onAction = {}, onNavigateBack = {})
    }
}

@Preview
@Composable
private fun ChatConversationDarkPreview() {
    ChatPreview(
        ChatUiState(peer = PreviewPeer, isPeerOnline = true, isPeerTyping = true, isLoading = false, items = PreviewItems),
        darkTheme = true,
    )
}

@Preview
@Composable
private fun ChatConversationLightPreview() {
    ChatPreview(ChatUiState(peer = PreviewPeer, isLoading = false, items = PreviewItems), darkTheme = false)
}

@Preview
@Composable
private fun ChatLoadingPreview() {
    ChatPreview(ChatUiState(), darkTheme = true)
}

@Preview
@Composable
private fun ChatEmptyPreview() {
    ChatPreview(ChatUiState(peer = PreviewPeer, isPeerOnline = true, isLoading = false), darkTheme = false)
}

@Preview
@Composable
private fun ChatUnavailablePreview() {
    ChatPreview(ChatUiState(isUnavailable = true, isLoading = false), darkTheme = true)
}
