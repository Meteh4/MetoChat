@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.ui.time.DateLabel
import com.metoly.metochat.feature.chat.impl.ui.audio.AudioPlayback
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloads
import com.metoly.metochat.feature.chat.impl.ui.model.ComposerModeUi
import com.metoly.metochat.feature.chat.impl.ui.model.ReplyUi
import io.github.kdroidfilter.composemediaplayer.audio.AudioPlayer
import kotlinx.collections.immutable.persistentListOf

@Composable
private fun ChatPreview(state: ChatUiState, darkTheme: Boolean) {
    MetoChatTheme(darkTheme = darkTheme) {
        ChatScreen(
            state = state,
            recording = { null },
            toastState = MetoToastState(),
            stickerToastState = MetoToastState(),
            mediaToastState = MetoToastState(),
            // Never plays in a preview, so no native player is created.
            playback = remember { AudioPlayback(createPlayer = ::AudioPlayer) },
            // Nothing is downloaded in a preview, so every file of somebody else shows its download.
            downloads = remember { MediaDownloads() },
            pickers = PreviewPickers,
            onImportStickers = {},
            onCreateStickerFromPhoto = {},
            requestMicrophone = {},
            onAction = {},
            navigation = PreviewNavigation,
        )
    }
}

@Preview
@Composable
private fun ChatConversationDarkPreview() {
    ChatPreview(
        ChatUiState(
            peer = PreviewPeer,
            isPeerOnline = true,
            isPeerTyping = true,
            isLoading = false,
            items = PreviewItems,
            canRecordVoice = true,
        ),
        darkTheme = true,
    )
}

@Preview
@Composable
private fun ChatConversationLightPreview() {
    ChatPreview(
        ChatUiState(
            peer = PreviewPeer,
            peerPresenceStatus = com.metoly.metochat.core.ui.time.PresenceStatusLabel.MinutesAgo(5),
            isLoading = false,
            items = PreviewItems,
        ),
        darkTheme = false,
    )
}

@Preview
@Composable
private fun ChatEncryptedConversationPreview() {
    ChatPreview(
        ChatUiState(
            peer = PreviewPeer,
            isLoading = false,
            items = persistentListOf(previewMessage(1, "See you soon!", isMine = false)),
            isEncrypted = true,
        ),
        darkTheme = false,
    )
}

@Preview
@Composable
private fun ChatLastSeenYesterdayDarkPreview() {
    ChatPreview(
        ChatUiState(
            peer = PreviewPeer,
            peerPresenceStatus = com.metoly.metochat.core.ui.time.PresenceStatusLabel.YesterdayAt("21:40"),
            isLoading = false,
            items = PreviewItems,
        ),
        darkTheme = true,
    )
}

@Preview
@Composable
private fun ChatReplyingPreview() {
    ChatPreview(
        ChatUiState(
            peer = PreviewPeer,
            isLoading = false,
            items = PreviewItems,
            composerMode = ComposerModeUi.Replying(
                ReplyUi(messageId = "id-4", isFromMe = false, kind = MessageKind.Text, text = "How about the café at 3?"),
            ),
        ),
        darkTheme = true,
    )
}

@Preview
@Composable
private fun ChatEditingOfflinePreview() {
    ChatPreview(
        ChatUiState(
            peer = PreviewPeer,
            isLoading = false,
            items = PreviewItems,
            isOffline = true,
            composerMode = ComposerModeUi.Editing(
                messageId = "id-8",
                isCaption = false,
                original = ReplyUi(messageId = "id-8", isFromMe = true, kind = MessageKind.Text, text = "Perfect, see you there!"),
            ),
        ),
        darkTheme = true,
    )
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

private val PreviewSearchResults = persistentListOf(
    ChatSearchResultUi(
        messageId = "id-8",
        text = "Perfect, see you there!",
        day = DateLabel.Today,
        time = "14:08",
    ),
    ChatSearchResultUi(
        messageId = "id-3",
        senderName = "Jane Doe",
        text = "How about the café at 3? There is a table free.",
        day = DateLabel.Yesterday,
        time = "18:40",
    ),
)

@Preview
@Composable
private fun ChatSearchPreview() {
    ChatPreview(
        ChatUiState(
            peer = PreviewPeer,
            isPeerOnline = true,
            isLoading = false,
            items = PreviewItems,
            search = ChatSearchUi(
                isActive = true,
                query = "there",
                results = PreviewSearchResults,
                isLoaded = true,
                hasMore = true,
            ),
        ),
        darkTheme = true,
    )
}

@Preview
@Composable
private fun ChatEncryptedDeviceSearchPreview() {
    ChatPreview(
        ChatUiState(
            peer = PreviewPeer,
            isLoading = false,
            items = PreviewItems,
            isEncrypted = true,
            canLoadOlder = true,
            search = ChatSearchUi(
                isActive = true,
                isLocal = true,
                localHistoryLimited = true,
                query = "there",
                results = PreviewSearchResults,
                isLoaded = true,
            ),
        ),
        darkTheme = false,
    )
}
