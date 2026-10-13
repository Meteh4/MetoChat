package com.metoly.metochat.feature.chat.impl.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.ui.time.DateLabel
import com.metoly.metochat.feature.chat.impl.ui.attachment.AttachmentPickers
import com.metoly.metochat.feature.chat.impl.ui.attachment.PhotoLibraryAccess
import com.metoly.metochat.feature.chat.impl.ui.audio.AudioPlayback
import com.metoly.metochat.feature.chat.impl.ui.model.ChatItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.ChatPeerUi
import com.metoly.metochat.feature.chat.impl.ui.model.ComposerModeUi
import com.metoly.metochat.feature.chat.impl.ui.model.DaySeparatorUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageStatusUi
import com.metoly.metochat.feature.chat.impl.ui.model.ReactionUi
import com.metoly.metochat.feature.chat.impl.ui.model.ReplyUi
import io.github.kdroidfilter.composemediaplayer.audio.AudioPlayer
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
    body = MessageBodyUi.Text(text),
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
    previewMessage(5, "Perfect, see you there!", isMine = true, status = MessageStatusUi.Seen, isLastInGroup = false).copy(
        messageId = "id-5",
        reply = ReplyUi(messageId = "id-4", isFromMe = false, kind = MessageKind.Text, text = "How about the café at 3?"),
        isEdited = true,
        reactions = persistentListOf(ReactionUi(emoji = "❤️", count = 1, isMine = false)),
    ),
    MessageItemUi(
        key = "preview:deleted",
        clientId = "client-deleted",
        messageId = "id-deleted",
        body = MessageBodyUi.Deleted,
        time = "14:04",
        isMine = false,
        status = null,
        isFirstInGroup = true,
        isLastInGroup = true,
    ),
    MessageItemUi(
        key = "preview:location",
        clientId = "client-location",
        body = MessageBodyUi.Location(latitude = 41.2867, longitude = 36.33, label = "Samsun Clock Tower"),
        time = "14:04",
        isMine = false,
        status = null,
        isFirstInGroup = false,
        isLastInGroup = true,
    ),
    MessageItemUi(
        key = "preview:voice",
        clientId = "client-voice",
        body = MessageBodyUi.Audio(
            source = MediaSource.Remote("preview/voice.m4a"),
            durationMillis = 7_000,
            waveform = persistentListOf(10, 40, 80, 100, 60, 30, 50, 90, 70, 20, 40, 60, 30, 10),
        ),
        time = "14:04",
        isMine = false,
        status = null,
        isFirstInGroup = false,
        isLastInGroup = false,
    ),
    MessageItemUi(
        key = "preview:audio-file",
        clientId = "client-audio-file",
        body = MessageBodyUi.AudioFile(
            source = MediaSource.Remote("preview/song.mp3"),
            fileName = "Karadeniz Akşamları.mp3",
            durationMillis = 213_000,
            details = "MP3 · 4.9 MB",
            caption = "Our song 🎶",
        ),
        time = "14:04",
        isMine = true,
        status = MessageStatusUi.Seen,
        isFirstInGroup = true,
        isLastInGroup = true,
    ),
    MessageItemUi(
        key = "preview:document",
        clientId = "client-document",
        body = MessageBodyUi.Document(
            source = MediaSource.Remote("preview/menu.pdf"),
            fileName = "Café menu.pdf",
            details = "PDF · 1.2 MB",
            caption = null,
        ),
        time = "14:04",
        isMine = false,
        status = null,
        isFirstInGroup = false,
        isLastInGroup = false,
    ),
    previewMessage(4, "How about the café at 3?", isMine = false).copy(
        messageId = "id-4",
        reactions = persistentListOf(ReactionUi(emoji = "👍", count = 2, isMine = true)),
    ),
    previewMessage(3, "Sure, where?", isMine = false, isFirstInGroup = false, isLastInGroup = false),
    previewMessage(2, "Hey! Want to grab a coffee today?", isMine = true, status = MessageStatusUi.Seen),
    DaySeparatorUi(key = "day:today", label = DateLabel.Today),
    previewMessage(1, "Good night 🌙", isMine = false),
    DaySeparatorUi(key = "day:monday", label = DateLabel.Text("Monday, 5 October")),
)

private val PreviewNavigation = ChatNavigation(
    onBack = {},
    onOpenMedia = { _, _ -> },
    onOpenLocation = {},
    onPickLocation = {},
    onOpenStarred = {},
)
private val PreviewPickers = AttachmentPickers(pickMedia = {}, takePhoto = {}, pickDocuments = {}, pickAudio = {}, pickStickers = {}, pickStickerPhoto = {})
private val PreviewPhotoAccess = PhotoLibraryAccess(request = {}, openSettings = {}, editSelection = null)

@Composable
private fun ChatPreview(state: ChatUiState, darkTheme: Boolean) {
    MetoChatTheme(darkTheme = darkTheme) {
        ChatScreen(
            state = state,
            recording = { null },
            toastState = MetoToastState(),
            // Never plays in a preview, so no native player is created.
            playback = remember { AudioPlayback(createPlayer = ::AudioPlayer) },
            pickers = PreviewPickers,
            onImportStickers = {},
            onCreateStickerFromPhoto = {},
            requestMicrophone = {},
            photoAccess = PreviewPhotoAccess,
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
    ChatPreview(ChatUiState(peer = PreviewPeer, isLoading = false, items = PreviewItems), darkTheme = false)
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
