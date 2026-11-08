@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.ui.time.DateLabel
import com.metoly.metochat.core.ui.time.PresenceStatusLabel
import com.metoly.metochat.feature.chat.impl.ui.audio.AudioPlayback
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloads
import com.metoly.metochat.feature.chat.impl.ui.model.ComposerLinkPreviewUi
import com.metoly.metochat.feature.chat.impl.ui.model.ComposerModeUi
import com.metoly.metochat.feature.chat.impl.ui.model.MentionCandidateUi
import com.metoly.metochat.feature.chat.impl.ui.model.MediaEditorUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageActionsUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageDeletionAnimationUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageDeletionUi
import com.metoly.metochat.feature.chat.impl.ui.model.ReplyUi
import com.metoly.metochat.feature.chat.impl.ui.model.StickerAssetUi
import io.github.kdroidfilter.composemediaplayer.audio.AudioPlayer
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.MutableStateFlow

@Composable
private fun ChatPreview(
    state: ChatUiState,
    darkTheme: Boolean,
    isPeerTyping: Boolean = false,
    peerPresenceStatus: PresenceStatusLabel? = null,
    peerOnlineMemberCount: Int = 0,
    stickerLibrary: ChatStickerLibraryState = ChatStickerLibraryState(),
    securityState: ChatSecurityStateUi = ChatSecurityStateUi(),
    availabilityState: ChatAvailabilityUi = ChatAvailabilityUi(isLoading = state.items.isEmpty()),
    composerMode: ComposerModeUi = ComposerModeUi.Compose,
    canRecordVoice: Boolean = false,
    isOffline: Boolean = false,
) {
    MetoChatTheme(darkTheme = darkTheme) {
        ChatScreen(
            state = state,
            isPeerTyping = remember(isPeerTyping) { MutableStateFlow(isPeerTyping) },
            peerPresenceStatus = remember(peerPresenceStatus) { MutableStateFlow(peerPresenceStatus) },
            peerOnlineMemberCount = remember(peerOnlineMemberCount) { MutableStateFlow(peerOnlineMemberCount) },
            stickerLibrary = remember(stickerLibrary) { MutableStateFlow(stickerLibrary) },
            stickerAssets = remember { MutableStateFlow<ImmutableList<StickerAssetUi>>(persistentListOf()) },
            votingPollIds = remember { MutableStateFlow<ImmutableList<String>>(persistentListOf()) },
            pagingState = remember { MutableStateFlow(ChatPagingUi()) },
            securityState = remember(securityState) { MutableStateFlow(securityState) },
            availabilityState = remember(availabilityState) { MutableStateFlow(availabilityState) },
            openingDocumentKey = remember { MutableStateFlow<String?>(null) },
            messageDeletion = remember { MutableStateFlow<MessageDeletionUi?>(null) },
            messageActions = remember { MutableStateFlow<MessageActionsUi?>(null) },
            messageDeletionAnimations = remember {
                MutableStateFlow<ImmutableList<MessageDeletionAnimationUi>>(persistentListOf())
            },
            stickerEditor = remember { MutableStateFlow<StickerEditorUi?>(null) },
            mediaEditor = remember { MutableStateFlow<MediaEditorUi?>(null) },
            stagedAttachments = remember { MutableStateFlow(ChatStagedAttachmentsUi()) },
            composerMode = remember(composerMode) { MutableStateFlow(composerMode) },
            deviceCapabilities = remember(canRecordVoice) {
                MutableStateFlow(ChatDeviceCapabilitiesUi(canRecordVoice = canRecordVoice))
            },
            pendingJumpMessageId = remember { MutableStateFlow<String?>(null) },
            composerLinkPreview = remember { MutableStateFlow<ComposerLinkPreviewUi?>(null) },
            mentionCandidates = remember {
                MutableStateFlow<ImmutableList<MentionCandidateUi>>(persistentListOf())
            },
            isPeerBlocked = remember { MutableStateFlow(false) },
            activeStickerPackId = remember { MutableStateFlow<String?>(null) },
            isMuted = remember { MutableStateFlow(false) },
            isArchived = remember { MutableStateFlow(false) },
            isMuteDialogVisible = remember { MutableStateFlow(false) },
            chatDeletionDialog = remember { MutableStateFlow(ChatDeletionDialogUi()) },
            isOffline = remember(isOffline) { MutableStateFlow(isOffline) },
            isScreenVisible = remember { MutableStateFlow(true) },
            recording = { null },
            toastState = MetoToastState(),
            stickerToastState = MetoToastState(),
            mediaToastState = MetoToastState(),
            // Never plays in a preview, so no native player is created.
            playback = remember { AudioPlayback(createPlayer = ::AudioPlayer) },
            // Nothing is downloaded in a preview, so every file of somebody else shows its download.
            downloads = remember { MediaDownloads() },
            pickers = PreviewPickers,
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
            items = PreviewItems,
        ),
        darkTheme = true,
        availabilityState = ChatAvailabilityUi(isLoading = false),
        canRecordVoice = true,
        isPeerTyping = true,
        peerPresenceStatus = PresenceStatusLabel.Online,
    )
}

@Preview
@Composable
private fun ChatConversationLightPreview() {
    ChatPreview(
        ChatUiState(
            peer = PreviewPeer,
            items = PreviewItems,
        ),
        darkTheme = false,
        peerPresenceStatus = PresenceStatusLabel.MinutesAgo(5),
    )
}

@Preview
@Composable
private fun ChatEncryptedConversationPreview() {
    ChatPreview(
        ChatUiState(
            peer = PreviewPeer,
            items = persistentListOf(previewMessage(1, "See you soon!", isMine = false)),
        ),
        darkTheme = false,
        securityState = ChatSecurityStateUi(isEncrypted = true),
    )
}

@Preview
@Composable
private fun ChatLastSeenYesterdayDarkPreview() {
    ChatPreview(
        ChatUiState(
            peer = PreviewPeer,
            items = PreviewItems,
        ),
        darkTheme = true,
        peerPresenceStatus = PresenceStatusLabel.YesterdayAt("21:40"),
    )
}

@Preview
@Composable
private fun ChatReplyingPreview() {
    ChatPreview(
        ChatUiState(
            peer = PreviewPeer,
            items = PreviewItems,
        ),
        darkTheme = true,
        composerMode = ComposerModeUi.Replying(
            ReplyUi(messageId = "id-4", isFromMe = false, kind = MessageKind.Text, text = "How about the café at 3?"),
        ),
    )
}

@Preview
@Composable
private fun ChatEditingOfflinePreview() {
    ChatPreview(
        ChatUiState(
            peer = PreviewPeer,
            items = PreviewItems,
        ),
        darkTheme = true,
        isOffline = true,
        composerMode = ComposerModeUi.Editing(
            messageId = "id-8",
            isCaption = false,
            original = ReplyUi(messageId = "id-8", isFromMe = true, kind = MessageKind.Text, text = "Perfect, see you there!"),
        ),
    )
}

@Preview
@Composable
private fun ChatLoadingPreview() {
    ChatPreview(ChatUiState(), darkTheme = true, availabilityState = ChatAvailabilityUi(isLoading = true))
}

@Preview
@Composable
private fun ChatEmptyPreview() {
    ChatPreview(
        ChatUiState(peer = PreviewPeer),
        darkTheme = false,
        availabilityState = ChatAvailabilityUi(isLoading = false),
        peerPresenceStatus = PresenceStatusLabel.Online,
    )
}

@Preview
@Composable
private fun ChatUnavailablePreview() {
    ChatPreview(
        ChatUiState(),
        darkTheme = true,
        availabilityState = ChatAvailabilityUi(isUnavailable = true, isLoading = false),
    )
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
    MetoChatTheme {
        ChatSearchScreen(ChatSearchUi(query = "there", results = PreviewSearchResults,
            isLoaded = true, hasMore = true), {}, {}, {})
    }
}

@Preview
@Composable
private fun ChatEncryptedDeviceSearchPreview() {
    MetoChatTheme {
        ChatSearchScreen(ChatSearchUi(isLocal = true, localHistoryLimited = true,
            query = "there", results = PreviewSearchResults, isLoaded = true), {}, {}, {})
    }
}
