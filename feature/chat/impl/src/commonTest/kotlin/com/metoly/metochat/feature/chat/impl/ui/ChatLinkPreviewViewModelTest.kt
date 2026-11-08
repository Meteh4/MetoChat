@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.connectivity.usecase.ObserveConnectivityUseCase
import com.metoly.metochat.core.domain.conversation.usecase.DeleteConversationUseCase
import com.metoly.metochat.core.domain.conversation.usecase.MarkConversationReadUseCase
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationUseCase
import com.metoly.metochat.core.domain.conversation.usecase.SetConversationArchivedUseCase
import com.metoly.metochat.core.domain.friend.usecase.BlockUserUseCase
import com.metoly.metochat.core.domain.friend.usecase.ObserveUserRelationshipUseCase
import com.metoly.metochat.core.domain.media.usecase.CancelVoiceRecordingUseCase
import com.metoly.metochat.core.domain.media.usecase.CompressVideoUseCase
import com.metoly.metochat.core.domain.media.usecase.DownloadMediaUseCase
import com.metoly.metochat.core.domain.media.usecase.GetOpenableFileUseCase
import com.metoly.metochat.core.domain.media.usecase.GetPlayableUrlUseCase
import com.metoly.metochat.core.domain.media.usecase.LoadImageBytesUseCase
import com.metoly.metochat.core.domain.media.usecase.ObserveStoredMediaUseCase
import com.metoly.metochat.core.domain.media.usecase.PreviewVideoUseCase
import com.metoly.metochat.core.domain.media.usecase.SendVoiceRecordingUseCase
import com.metoly.metochat.core.domain.media.usecase.StartVoiceRecordingUseCase
import com.metoly.metochat.core.domain.media.video.NoVideoCompressor
import com.metoly.metochat.core.domain.media.video.NoVideoToolkit
import com.metoly.metochat.core.domain.message.usecase.ClearComposerDraftUseCase
import com.metoly.metochat.core.domain.message.usecase.DeleteMessageForEveryoneUseCase
import com.metoly.metochat.core.domain.message.usecase.DeleteMessagesForMeUseCase
import com.metoly.metochat.core.domain.message.usecase.DiscardMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.DecryptMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.DeviceTrustUseCase
import com.metoly.metochat.core.domain.message.usecase.EditMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.LoadOlderMessagesUseCase
import com.metoly.metochat.core.domain.message.usecase.ObserveMessagesUseCase
import com.metoly.metochat.core.domain.message.usecase.ObserveTypingUsersUseCase
import com.metoly.metochat.core.domain.message.usecase.ReadComposerDraftUseCase
import com.metoly.metochat.core.domain.message.usecase.RetryMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.SaveComposerDraftUseCase
import com.metoly.metochat.core.domain.message.usecase.SearchMessagesUseCase
import com.metoly.metochat.core.domain.message.usecase.SendMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.SetMessageReactionUseCase
import com.metoly.metochat.core.domain.message.usecase.SetMessageStarUseCase
import com.metoly.metochat.core.domain.message.usecase.SetTypingUseCase
import com.metoly.metochat.core.domain.message.usecase.UnfurlLinkUseCase
import com.metoly.metochat.core.domain.message.usecase.VoteOnPollUseCase
import com.metoly.metochat.core.domain.notification.usecase.SetActiveConversationUseCase
import com.metoly.metochat.core.domain.notification.usecase.SetConversationMutedUseCase
import com.metoly.metochat.core.domain.presence.usecase.ObserveOnlineUsersUseCase
import com.metoly.metochat.core.domain.presence.usecase.ObserveUserPresenceUseCase
import com.metoly.metochat.core.domain.sticker.CreateStickerPackUseCase
import com.metoly.metochat.core.domain.sticker.DeleteStickerPackUseCase
import com.metoly.metochat.core.domain.sticker.ImportStickerFilesUseCase
import com.metoly.metochat.core.domain.sticker.LoadStickerPhotoUseCase
import com.metoly.metochat.core.domain.sticker.ObserveRecentStickersUseCase
import com.metoly.metochat.core.domain.sticker.ObserveStickerBackupStatusUseCase
import com.metoly.metochat.core.domain.sticker.ObserveStickerPacksUseCase
import com.metoly.metochat.core.domain.sticker.RecordStickerUseUseCase
import com.metoly.metochat.core.domain.sticker.RemoveStickerBackgroundUseCase
import com.metoly.metochat.core.domain.sticker.RemoveStickerUseCase
import com.metoly.metochat.core.domain.sticker.RenameStickerPackUseCase
import com.metoly.metochat.core.domain.sticker.RequestStickerBackupUseCase
import com.metoly.metochat.core.domain.sticker.SaveStickerUseCase
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.LinkPreview
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeComposerDraftRepository
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeConnectivityRepository
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeConversationRepository
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeFriendRepository
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeInAppNotificationCenter
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeMediaFileRepository
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeMediaRepository
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeMessageRepository
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeNotificationRepository
import com.metoly.metochat.feature.chat.impl.ui.fake.FakePresenceRepository
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeStickerBackupRepository
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeStickerLibraryRepository
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeTypingRepository
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeVoiceRecorder
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloads
import com.metoly.metochat.feature.chat.impl.ui.model.ComposerLinkPreviewUi
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.TimeZone

@OptIn(ExperimentalCoroutinesApi::class)
class ChatLinkPreviewViewModelTest {

    /** A device with no identity yet: decryption fails, which is what the E2EE tests expect. */
    private val cryptoPlatform = CryptoPlatform()

    private val dispatcher = StandardTestDispatcher()
    private val conversationId = ConversationId("conversation")
    private val jane = UserProfile(id = UserId("jane"), username = "jane", displayName = "Jane Doe")
    private val now = Instant.parse("2026-10-08T12:00:00Z")

    private val conversations = FakeConversationRepository()
    private val messages = FakeMessageRepository()
    private val connectivity = FakeConnectivityRepository()
    private val composerDrafts = FakeComposerDraftRepository()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        conversations.conversation.value = AppResult.Success(
            ConversationPreview(id = conversationId, peer = jane, lastActivityAt = now),
        )
        messages.timeline.tryEmit(
            AppResult.Success(MessageTimeline(viewerId = UserId("me"), messages = emptyList(), isLoaded = true)),
        )
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun TestScope.createViewModel(): ChatViewModel {
        val mediaFiles = FakeMediaFileRepository()
        val downloadMedia = DownloadMediaUseCase(mediaFiles)
        val recorder = FakeVoiceRecorder()
        val media = FakeMediaRepository()
        val stickers = FakeStickerLibraryRepository()
        val backup = FakeStickerBackupRepository()
        val vm = ChatViewModel(
            conversationId = conversationId,
            useCases = ChatUseCases(
                observeConversation = ObserveConversationUseCase(conversations),
                observeMessages = ObserveMessagesUseCase(messages),
                observeTypingUsers = ObserveTypingUsersUseCase(FakeTypingRepository()),
                observeOnlineUsers = ObserveOnlineUsersUseCase(FakePresenceRepository()),
                observeUserPresence = ObserveUserPresenceUseCase(FakePresenceRepository()),
                loadOlderMessages = LoadOlderMessagesUseCase(messages),
                sendMessage = SendMessageUseCase(messages),
                retryMessage = RetryMessageUseCase(messages),
                discardMessage = DiscardMessageUseCase(messages),
                decryptMessage = DecryptMessageUseCase(cryptoPlatform, messages),
                deviceTrust = DeviceTrustUseCase(cryptoPlatform),
                setTyping = SetTypingUseCase(FakeTypingRepository()),
                markConversationRead = MarkConversationReadUseCase(conversations),
                observeConnectivity = ObserveConnectivityUseCase(connectivity),
                editMessage = EditMessageUseCase(messages),
                deleteMessageForEveryone = DeleteMessageForEveryoneUseCase(messages),
                deleteMessagesForMe = DeleteMessagesForMeUseCase(messages),
                setMessageReaction = SetMessageReactionUseCase(messages),
                setMessageStar = SetMessageStarUseCase(messages),
                voteOnPoll = VoteOnPollUseCase(messages),
                deleteConversation = DeleteConversationUseCase(conversations),
                setConversationMuted = SetConversationMutedUseCase(FakeNotificationRepository()),
                setConversationArchived = SetConversationArchivedUseCase(conversations),
                setActiveConversation = SetActiveConversationUseCase(FakeInAppNotificationCenter()),
                media = ChatMediaUseCases(
                    startVoiceRecording = StartVoiceRecordingUseCase(recorder),
                    sendVoiceRecording = SendVoiceRecordingUseCase(recorder, SendMessageUseCase(messages)),
                    cancelVoiceRecording = CancelVoiceRecordingUseCase(recorder),
                    downloadMedia = downloadMedia,
                    observeStoredMedia = ObserveStoredMediaUseCase(mediaFiles),
                    getPlayableUrl = GetPlayableUrlUseCase(media, mediaFiles),
                    getOpenableFile = GetOpenableFileUseCase(downloadMedia),
                    previewVideo = PreviewVideoUseCase(NoVideoToolkit),
                    compressVideo = CompressVideoUseCase(NoVideoCompressor),
                ),
                stickers = ChatStickerUseCases(
                    observePacks = ObserveStickerPacksUseCase(stickers),
                    observeRecent = ObserveRecentStickersUseCase(stickers),
                    observeBackupStatus = ObserveStickerBackupStatusUseCase(backup),
                    requestBackup = RequestStickerBackupUseCase(backup),
                    recordUse = RecordStickerUseUseCase(stickers),
                    createPack = CreateStickerPackUseCase(stickers),
                    renamePack = RenameStickerPackUseCase(stickers),
                    deletePack = DeleteStickerPackUseCase(stickers),
                    importStickers = ImportStickerFilesUseCase(stickers),
                    saveSticker = SaveStickerUseCase(stickers),
                    removeSticker = RemoveStickerUseCase(stickers),
                    removeBackground = RemoveStickerBackgroundUseCase(stickers),
                    loadPhoto = LoadStickerPhotoUseCase(stickers),
                    loadImageBytes = LoadImageBytesUseCase(media),
                ),
                peer = ChatPeerUseCases(
                    observeRelationship = ObserveUserRelationshipUseCase(FakeFriendRepository()),
                    blockUser = BlockUserUseCase(FakeFriendRepository()),
                ),
                composerDraft = ChatComposerDraftUseCases(
                    read = ReadComposerDraftUseCase(composerDrafts),
                    save = SaveComposerDraftUseCase(composerDrafts),
                    clear = ClearComposerDraftUseCase(composerDrafts),
                ),
                unfurlLink = UnfurlLinkUseCase(messages),
            ),
            clock = object : Clock {
                override fun now(): Instant = now
            },
            downloads = MediaDownloads(),
            applicationScope = backgroundScope,
            timeZone = { TimeZone.UTC },
            mappingDispatcher = dispatcher,
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.composerLinkPreview.collect {} }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.messageActions.collect {} }
        runCurrent()
        return vm
    }

    @Test
    fun `typing a URL transitions composer preview from loading to loaded and attaches optimistic preview on send`() = runTest {
        val gate = CompletableDeferred<Unit>()
        messages.unfurlGate = gate
        messages.linkPreviews["https://kotlinlang.org"] = AppResult.Success(
            LinkPreview(
                url = "https://kotlinlang.org/",
                domain = "kotlinlang.org",
                title = "Kotlin Programming Language",
            ),
        )
        val vm = createViewModel()
        val stateEmissions = mutableListOf<ChatUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.state.collect { stateEmissions += it }
        }
        advanceUntilIdle()
        val emissionsBeforePreview = stateEmissions.size

        vm.onAction(ChatAction.InputChanged("Look at https://kotlinlang.org"))
        advanceTimeBy(500)
        runCurrent()

        val loading = assertIs<ComposerLinkPreviewUi.Loading>(vm.composerLinkPreview.value)
        assertEquals("kotlinlang.org", loading.domain)
        assertEquals(emissionsBeforePreview, stateEmissions.size)

        gate.complete(Unit)
        advanceUntilIdle()

        val loaded = assertIs<ComposerLinkPreviewUi.Loaded>(vm.composerLinkPreview.value)
        assertEquals("Kotlin Programming Language", loaded.preview.title)
        assertEquals(emissionsBeforePreview, stateEmissions.size)

        vm.onAction(ChatAction.SendMessage("Look at https://kotlinlang.org"))
        runCurrent()

        val sent = assertIs<MessageDraft.Text>(messages.sent.single())
        assertFalse(sent.suppressLinkPreview)
        assertEquals("Kotlin Programming Language", sent.linkPreview?.title)
        assertNull(vm.composerLinkPreview.value)
    }

    @Test
    fun `dismissing composer link preview hides card sends suppress flag and resets for a new URL`() = runTest {
        messages.linkPreviews["https://kotlinlang.org"] = AppResult.Success(
            LinkPreview(url = "https://kotlinlang.org/", domain = "kotlinlang.org", title = "Kotlin"),
        )
        messages.linkPreviews["https://github.com"] = AppResult.Success(
            LinkPreview(url = "https://github.com/", domain = "github.com", title = "GitHub"),
        )
        val vm = createViewModel()

        vm.onAction(ChatAction.InputChanged("https://kotlinlang.org"))
        advanceTimeBy(500)
        advanceUntilIdle()
        assertIs<ComposerLinkPreviewUi.Loaded>(vm.composerLinkPreview.value)

        vm.onAction(ChatAction.DismissComposerLinkPreview)
        runCurrent()
        assertNull(vm.composerLinkPreview.value)

        // Switching to a different URL resolves the new preview:
        vm.onAction(ChatAction.InputChanged("https://github.com"))
        advanceTimeBy(500)
        advanceUntilIdle()
        val second = assertIs<ComposerLinkPreviewUi.Loaded>(vm.composerLinkPreview.value)
        assertEquals("GitHub", second.preview.title)

        // Dismissing the second URL sends `suppressLinkPreview = true`:
        vm.onAction(ChatAction.DismissComposerLinkPreview)
        runCurrent()
        vm.onAction(ChatAction.SendMessage("https://github.com"))
        runCurrent()

        val sent = assertIs<MessageDraft.Text>(messages.sent.single())
        assertTrue(sent.suppressLinkPreview)
        assertNull(sent.linkPreview)
    }

    @Test
    fun `typing a URL while offline stays quiet and never calls server unfurl`() = runTest {
        connectivity.isOnline.value = false
        val vm = createViewModel()
        runCurrent()

        vm.onAction(ChatAction.InputChanged("https://kotlinlang.org"))
        advanceTimeBy(1_000)
        advanceUntilIdle()

        assertNull(vm.composerLinkPreview.value)
        assertTrue(messages.unfurledUrls.isEmpty())
    }

    @Test
    fun `message actions expose primaryLinkUrl for Copy link and search results include unfurled link title`() = runTest {
        val youtubeMessage = Message(
            id = MessageId("msg-yt"),
            clientId = ClientMessageId("client-yt"),
            conversationId = conversationId,
            senderId = UserId("jane"),
            content = MessageContent.Text("Check this out: https://youtu.be/s3a4OQR-10M?list=RDs3a4OQR-10M"),
            sentAt = now,
            linkPreview = LinkPreview(
                url = "https://youtu.be/s3a4OQR-10M?list=RDs3a4OQR-10M",
                domain = "youtu.be",
                title = "Tame Impala - Loser (Official Video)",
            ),
        )
        messages.timeline.tryEmit(
            AppResult.Success(
                MessageTimeline(
                    viewerId = UserId("me"),
                    messages = listOf(youtubeMessage),
                    isLoaded = true,
                ),
            ),
        )
        messages.searchPages += AppResult.Success(SearchPage(items = listOf(youtubeMessage)))

        val vm = createViewModel()
        vm.onAction(ChatAction.OpenMessageActions("jane:client-yt"))
        runCurrent()

        assertEquals(
            "https://youtu.be/s3a4OQR-10M?list=RDs3a4OQR-10M",
            vm.messageActions.value?.primaryLinkUrl,
        )

        // Tombstoning the message clears `primaryLinkUrl` on open actions sheet:
        messages.timeline.tryEmit(
            AppResult.Success(
                MessageTimeline(
                    viewerId = UserId("me"),
                    messages = listOf(youtubeMessage.copy(content = MessageContent.Deleted, linkPreview = null)),
                    isLoaded = true,
                ),
            ),
        )
        runCurrent()
        assertNull(vm.messageActions.value?.primaryLinkUrl)

        // Searching "Tame Impala" displays the unfurled title & domain in `ChatSearchResultUi`:
        val searchVm = ChatSearchViewModel(
            conversationId = conversationId, observeMessages = ObserveMessagesUseCase(messages),
            observeConversation = ObserveConversationUseCase(conversations), searchMessages = SearchMessagesUseCase(messages),
            decryptMessage = DecryptMessageUseCase(cryptoPlatform, messages),
            security = com.metoly.metochat.core.domain.message.usecase.ConversationSecurityUseCase(
                FakeChatDeviceKeys(encrypted = false), DeviceTrustUseCase(cryptoPlatform)),
            openingCache = ChatOpeningCache(currentUserId = { null }), mappingDispatcher = dispatcher,
            clock = object : Clock {
                override fun now(): Instant = now
            },
            timeZone = { TimeZone.UTC },
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { searchVm.state.collect {} }
        searchVm.onAction(ChatSearchAction.QueryChanged("Tame Impala"))
        advanceUntilIdle()

        val resultRow = searchVm.state.value.results.single()
        assertEquals("youtu.be", resultRow.detail)
        assertTrue(resultRow.text?.contains("Tame Impala - Loser (Official Video)") == true)
    }
}
