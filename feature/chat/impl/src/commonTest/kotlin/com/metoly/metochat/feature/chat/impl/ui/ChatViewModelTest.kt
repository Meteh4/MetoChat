@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.connectivity.usecase.ObserveConnectivityUseCase
import com.metoly.metochat.core.domain.conversation.usecase.DeleteConversationUseCase
import com.metoly.metochat.core.domain.conversation.usecase.SetConversationArchivedUseCase
import com.metoly.metochat.core.domain.conversation.usecase.MarkConversationReadUseCase
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationUseCase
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
import com.metoly.metochat.core.domain.media.video.VideoCompressor
import com.metoly.metochat.core.domain.message.MessageActionPolicy
import com.metoly.metochat.core.domain.message.repository.DirectMessageParticipants
import com.metoly.metochat.core.domain.message.usecase.ClearComposerDraftUseCase
import com.metoly.metochat.core.domain.message.usecase.DeleteMessageForEveryoneUseCase
import com.metoly.metochat.core.domain.message.usecase.DeleteMessagesForMeUseCase
import com.metoly.metochat.core.domain.message.usecase.DiscardMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.DecryptMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.DeviceTrustUseCase
import com.metoly.metochat.core.domain.message.usecase.EditMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.LoadOlderMessagesUseCase
import com.metoly.metochat.core.domain.message.usecase.ObserveMessagesUseCase
import com.metoly.metochat.core.domain.message.usecase.ObserveRecentReactionsUseCase
import com.metoly.metochat.core.domain.message.usecase.ObserveTypingUsersUseCase
import com.metoly.metochat.core.domain.message.usecase.ReadComposerDraftUseCase
import com.metoly.metochat.core.domain.message.usecase.RetryMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.SaveComposerDraftUseCase
import com.metoly.metochat.core.domain.message.usecase.ConversationSecurityUseCase
import com.metoly.metochat.core.domain.message.repository.E2eeDeviceKeys
import com.metoly.metochat.core.domain.message.usecase.SearchMessagesUseCase
import com.metoly.metochat.core.domain.message.usecase.SendMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.SetMessageReactionUseCase
import com.metoly.metochat.core.domain.message.usecase.SetMessageStarUseCase
import com.metoly.metochat.core.domain.message.usecase.SetTypingUseCase
import com.metoly.metochat.core.domain.message.usecase.UnfurlLinkUseCase
import com.metoly.metochat.core.domain.message.usecase.VerifySafetyNumberUseCase
import com.metoly.metochat.core.domain.device.MlsDeviceComparison
import com.metoly.metochat.core.domain.device.MlsDeviceComparisonFailure
import com.metoly.metochat.core.domain.device.MlsDeviceComparisonRepository
import com.metoly.metochat.core.domain.device.GetMlsDeviceComparisonsUseCase
import com.metoly.metochat.core.domain.device.MarkMlsDeviceComparedUseCase
import com.metoly.metochat.core.domain.message.usecase.VoteOnPollUseCase
import com.metoly.metochat.core.domain.notification.usecase.SetActiveConversationUseCase
import com.metoly.metochat.core.domain.notification.usecase.SetConversationMutedUseCase
import com.metoly.metochat.core.domain.presence.usecase.ObserveOnlineUsersUseCase
import com.metoly.metochat.core.domain.presence.usecase.ObserveUserPresenceUseCase
import com.metoly.metochat.core.domain.qrcode.QrCodeScanner
import com.metoly.metochat.core.domain.qrcode.QrCodeScannerCallback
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
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.DeviceFingerprint
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationParticipant
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.ConversationRole
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaFileKind
import com.metoly.metochat.core.model.media.MediaQuality
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.media.RecordingError
import com.metoly.metochat.core.model.media.StoredMediaFile
import com.metoly.metochat.core.model.message.AudioAttachment
import com.metoly.metochat.core.model.message.AudioFileAttachment
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.ComposerDraft
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageCursor
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.message.MessageReaction
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.OutgoingMessage
import com.metoly.metochat.core.model.message.OutgoingMessageStatus
import com.metoly.metochat.core.model.message.SealedContent
import com.metoly.metochat.core.model.message.toReplyPreview
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.model.sticker.StickerBackupDelayReason
import com.metoly.metochat.core.model.sticker.StickerBackupStatus
import com.metoly.metochat.core.model.sticker.StickerLibraryError
import com.metoly.metochat.core.model.sticker.StickerRef
import com.metoly.metochat.core.model.notification.MuteDuration
import com.metoly.metochat.core.model.friend.UserRelationship
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.time.DateLabel
import com.metoly.metochat.core.ui.time.PresenceStatusLabel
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
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloadUi
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloads
import com.metoly.metochat.feature.chat.impl.ui.model.AttachSource
import com.metoly.metochat.feature.chat.impl.ui.model.ComposerModeUi
import com.metoly.metochat.feature.chat.impl.ui.model.ImageEditsUi
import com.metoly.metochat.feature.chat.impl.ui.model.MediaFileUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageDeletionUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import io.github.yuroyami.imagekodec.ImageKodec
import io.github.yuroyami.imagekodec.KiteBitmap
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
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
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {

    private companion object {
        /** Longer than the view model's stop timeout. */
        const val STOPPED_FOR_MILLIS = 10_000L

        /** Longer than the pause after which the composer draft is written (ADR 0034). */
        const val DRAFT_PAUSE_MILLIS = 1_000L
    }

    /** A device with no identity yet: decryption fails, which is what the E2EE tests expect. */
    private val cryptoPlatform = CryptoPlatform()

    private val dispatcher = StandardTestDispatcher()
    private val conversationId = ConversationId("conversation")
    private val jane = UserProfile(id = UserId("jane"), username = "jane", displayName = "Jane Doe")
    private var now = Instant.parse("2026-10-08T12:00:00Z")

    private val conversations = FakeConversationRepository()
    private val messages = FakeMessageRepository()
    private val typing = FakeTypingRepository()
    private val presence = FakePresenceRepository()
    private val media = FakeMediaRepository()
    private val mediaFiles = FakeMediaFileRepository()
    private val downloadMedia = DownloadMediaUseCase(mediaFiles)
    private val recorder = FakeVoiceRecorder()
    private val friends = FakeFriendRepository()
    private val connectivity = FakeConnectivityRepository()
    private val stickers = FakeStickerLibraryRepository()
    private val backup = FakeStickerBackupRepository()
    private val notifications = FakeNotificationRepository()
    private val notificationCenter = FakeInAppNotificationCenter()
    private val composerDrafts = FakeComposerDraftRepository()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun preview(unreadCount: Int = 0, mutedUntil: Instant? = null) = ConversationPreview(
        id = conversationId,
        peer = jane,
        lastActivityAt = now,
        unreadCount = unreadCount,
        mutedUntil = mutedUntil,
    )

    /** The same chat as a group with [jane] in it, so a quoted message can carry her name. */
    private fun groupPreview(vararg others: UserProfile) = ConversationPreview(
        id = conversationId,
        peer = null,
        lastActivityAt = now,
        kind = ConversationKind.Group,
        title = "Weekend plans",
        participants = others.map { profile -> ConversationParticipant(profile = profile, role = ConversationRole.Member) },
    )

    private fun message(n: Int, sender: String = "jane") = Message(
        id = MessageId("id-$n"),
        clientId = ClientMessageId("client-$n"),
        conversationId = conversationId,
        senderId = UserId(sender),
        content = MessageContent.Text("Message $n"),
        sentAt = Instant.fromEpochSeconds(now.epochSeconds - 60 + n),
    )

    private fun timeline(vararg items: Message, hasOlder: Boolean = false) = AppResult.Success(
        MessageTimeline(viewerId = UserId("me"), messages = items.toList(), hasOlderMessages = hasOlder, isLoaded = true),
    )

    private suspend fun sealedIncoming(): Pair<Message, String> {
        val recipient = cryptoPlatform.ensureIdentity()
        val sender = CryptoPlatform().also { it.ensureIdentity() }
        val message = message(1)
        val sealed = sender.encryptSession(
            recipient.publicKey,
            SealedContent.encode(
                MessageContent.Text("hello without a QR scan"),
                SealedContent.Context(conversationId.value, message.clientId.value),
            ),
        )
        val row = message.copy(content = MessageContent.Encrypted(sealed.ciphertext, sealed.nonce, sealed.senderKeyId))
        messages.stored[row.id] = row
        return row to sender.identityOrNull()!!.publicKey
    }

    private fun videoFile() = MediaFileUi(
        fileName = "clip.mp4",
        kind = MediaFileKind.Video,
        mimeType = "video/mp4",
        sizeBytes = 8_412_660,
    )

    private fun photoFile() = MediaFileUi(
        fileName = "photo.jpg",
        kind = MediaFileKind.Image,
        mimeType = "image/jpeg",
        sizeBytes = 486_211,
    )

    private fun storedVideo() = StoredMediaFile(
        path = "c/u/1/0.mp4",
        localPath = "/files/media/c_u_1_0.mp4",
        fileName = "clip.mp4",
        kind = MediaFileKind.Video,
        mimeType = "video/mp4",
        sizeBytes = 8_412_660,
        downloadedAtMicros = now.epochSeconds * 1_000_000,
        savedToDevice = false,
    )

    private fun TestScope.createViewModel(
        collectState: Boolean = true,
        compressor: VideoCompressor = NoVideoCompressor,
        openingCache: ChatOpeningCache = ChatOpeningCache(currentUserId = { null }),
        encrypted: Boolean = false,
        deviceKeys: FakeChatDeviceKeys = FakeChatDeviceKeys(),
        qrCodeScanner: QrCodeScanner = NoQrCodeScanner,
        mlsComparisonRepository: MlsDeviceComparisonRepository? = null,
    ): Pair<ChatViewModel, List<ChatEffect>> {
        val security = if (encrypted) {
            ConversationSecurityUseCase(deviceKeys, DeviceTrustUseCase(cryptoPlatform))
        } else {
            null
        }
        val viewModel = ChatViewModel(
            conversationId = conversationId,
            useCases = ChatUseCases(
                observeConversation = ObserveConversationUseCase(conversations),
                observeMessages = ObserveMessagesUseCase(messages),
                observeTypingUsers = ObserveTypingUsersUseCase(typing),
                observeOnlineUsers = ObserveOnlineUsersUseCase(presence),
                observeUserPresence = ObserveUserPresenceUseCase(presence),
                loadOlderMessages = LoadOlderMessagesUseCase(messages),
                sendMessage = SendMessageUseCase(messages),
                retryMessage = RetryMessageUseCase(messages),
                discardMessage = DiscardMessageUseCase(messages),
                decryptMessage = DecryptMessageUseCase(cryptoPlatform, messages, dispatcher),
                deviceTrust = DeviceTrustUseCase(cryptoPlatform),
                setTyping = SetTypingUseCase(typing),
                markConversationRead = MarkConversationReadUseCase(conversations),
                observeConnectivity = ObserveConnectivityUseCase(connectivity),
                editMessage = EditMessageUseCase(messages),
                deleteMessageForEveryone = DeleteMessageForEveryoneUseCase(messages),
                deleteMessagesForMe = DeleteMessagesForMeUseCase(messages),
                setMessageReaction = SetMessageReactionUseCase(messages),
                setMessageStar = SetMessageStarUseCase(messages),
                voteOnPoll = VoteOnPollUseCase(messages),
                deleteConversation = DeleteConversationUseCase(conversations),
                setConversationMuted = SetConversationMutedUseCase(notifications),
                setConversationArchived = SetConversationArchivedUseCase(conversations),
                setActiveConversation = SetActiveConversationUseCase(notificationCenter),
                media = ChatMediaUseCases(
                    startVoiceRecording = StartVoiceRecordingUseCase(recorder),
                    sendVoiceRecording = SendVoiceRecordingUseCase(recorder, SendMessageUseCase(messages)),
                    cancelVoiceRecording = CancelVoiceRecordingUseCase(recorder),
                    downloadMedia = downloadMedia,
                    observeStoredMedia = ObserveStoredMediaUseCase(mediaFiles),
                    getPlayableUrl = GetPlayableUrlUseCase(media, mediaFiles),
                    getOpenableFile = GetOpenableFileUseCase(downloadMedia),
                    previewVideo = PreviewVideoUseCase(NoVideoToolkit),
                    compressVideo = CompressVideoUseCase(compressor),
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
                    observeRelationship = ObserveUserRelationshipUseCase(friends),
                    blockUser = BlockUserUseCase(friends),
                ),
                composerDraft = ChatComposerDraftUseCases(
                    read = ReadComposerDraftUseCase(composerDrafts),
                    save = SaveComposerDraftUseCase(composerDrafts),
                    clear = ClearComposerDraftUseCase(composerDrafts),
                ),
                unfurlLink = UnfurlLinkUseCase(messages),
                observeRecentReactions = ObserveRecentReactionsUseCase(messages),
                security = security,
                verifySafetyNumber = if (encrypted) VerifySafetyNumberUseCase(cryptoPlatform) else null,
                getMlsDeviceComparisons = mlsComparisonRepository?.let(::GetMlsDeviceComparisonsUseCase),
                markMlsDeviceCompared = mlsComparisonRepository?.let(::MarkMlsDeviceComparedUseCase),
            ),
            clock = object : Clock {
                override fun now(): Instant = now
            },
            downloads = MediaDownloads(),
            applicationScope = backgroundScope,
            timeZone = { TimeZone.UTC },
            mappingDispatcher = dispatcher,
            openingCache = openingCache,
            qrCodeScanner = qrCodeScanner,
        )
        val collectorDispatcher = UnconfinedTestDispatcher(testScheduler)
        val effects = mutableListOf<ChatEffect>()
        if (collectState) backgroundScope.launch(collectorDispatcher) { viewModel.state.collect {} }
        backgroundScope.launch(collectorDispatcher) { viewModel.stickerLibrary.collect {} }
        backgroundScope.launch(collectorDispatcher) { viewModel.stickerAssets.collect {} }
        backgroundScope.launch(collectorDispatcher) { viewModel.votingPollIds.collect {} }
        backgroundScope.launch(collectorDispatcher) { viewModel.openingDocumentKey.collect {} }
        backgroundScope.launch(collectorDispatcher) { viewModel.messageDeletion.collect {} }
        backgroundScope.launch(collectorDispatcher) { viewModel.messageDeletionAnimations.collect {} }
        backgroundScope.launch(collectorDispatcher) { viewModel.pendingJumpMessageId.collect {} }
        backgroundScope.launch(collectorDispatcher) { viewModel.mentionCandidates.collect {} }
        backgroundScope.launch(collectorDispatcher) { viewModel.activeStickerPackId.collect {} }
        backgroundScope.launch(collectorDispatcher) { viewModel.messageActions.collect {} }
        backgroundScope.launch(collectorDispatcher) { viewModel.stagedAttachments.collect {} }
        backgroundScope.launch(collectorDispatcher) { viewModel.composerMode.collect {} }
        backgroundScope.launch(collectorDispatcher) { viewModel.pagingState.collect {} }
        backgroundScope.launch(collectorDispatcher) { viewModel.isOffline.collect {} }
        backgroundScope.launch(collectorDispatcher) { viewModel.effects.collect { effects += it } }
        return viewModel to effects
    }

    @Test
    fun comingBackAfterThePauseKeepsTheMessagesWithoutALoadingFlash() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(collectState = false)
        val screen = backgroundScope.launch { viewModel.state.collect {} }
        conversations.conversation.value = AppResult.Success(preview())
        messages.timeline.emit(timeline(message(2), message(1, sender = "me")))
        presence.online.value = setOf(jane.id)
        advanceUntilIdle()
        val before = viewModel.state.value

        // The media viewer (or another app) was in front long enough for the streams to stop.
        screen.cancel()
        advanceTimeBy(STOPPED_FOR_MILLIS.milliseconds)
        runCurrent()
        val seen = mutableListOf<ChatUiState>()
        backgroundScope.launch { viewModel.state.collect { seen += it } }
        advanceUntilIdle()

        // Never the placeholder: it would recreate the list and lose the reading position.
        assertTrue(seen.none { it.items.isEmpty() || it.peer == null })
        assertEquals(before.items, viewModel.state.value.items)
    }

    @Test
    fun reopeningChatStartsWithCachedMessagesBeforeAnyFlowEmits() = runTest(dispatcher) {
        val openingCache = ChatOpeningCache(currentUserId = { "me" })
        val (first, _) = createViewModel(openingCache = openingCache)
        conversations.conversation.value = AppResult.Success(preview())
        messages.timeline.emit(timeline(message(2), message(1, sender = "me")))
        advanceUntilIdle()
        val expected = first.state.value.items
        assertTrue(expected.isNotEmpty())

        // A route that was popped gets a new ViewModel. Its very first public state must already
        // contain the warm messages; no scheduler turn or repository emission is needed first.
        val (reopened, _) = createViewModel(openingCache = openingCache)

        assertFalse(reopened.availabilityState.value.isLoading)
        assertEquals(expected, reopened.state.value.items)
    }

    @Test
    fun showsPeerMessagesAndIsolatesTypingFromChatUiState() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(collectState = false)
        val stateEmissions = mutableListOf<ChatUiState>()
        val typingEmissions = mutableListOf<Boolean>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { stateEmissions += it }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.isPeerTyping.collect { typingEmissions += it }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.availabilityState.collect {} }
        assertTrue(viewModel.availabilityState.value.isLoading)

        conversations.conversation.value = AppResult.Success(preview())
        messages.timeline.emit(timeline(message(2), message(1, sender = "me")))
        presence.online.value = setOf(jane.id)
        advanceUntilIdle()
        val emissionsBeforeTyping = stateEmissions.size

        typing.typingUserIds.value = setOf(jane.id)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertFalse(viewModel.availabilityState.value.isLoading)
        assertEquals("Jane Doe", state.peer?.title)
        assertTrue(typingEmissions.last())
        assertEquals(emissionsBeforeTyping, stateEmissions.size)
        assertEquals(listOf(false, true), state.items.mapNotNull { (it as? MessageItemUi)?.isMine })
    }

    @Test
    fun severalUndecryptableMessagesProduceOneAggregateEffect() = runTest(dispatcher) {
        val sealed = (1..3).map { n ->
            message(n).copy(
                content = MessageContent.Encrypted(
                    ciphertext = "ciphertext-$n",
                    nonce = "nonce-$n",
                    senderKeyId = "key-$n",
                ),
            )
        }
        sealed.forEach { messages.stored[it.id] = it }
        val (viewModel, effects) = createViewModel()

        messages.timeline.emit(timeline(*sealed.toTypedArray()))
        runCurrent()
        val itemsBeforeRetry = viewModel.state.value.items
        viewModel.onAction(ChatAction.VisibilityChanged(isVisible = true))
        runCurrent()
        advanceTimeBy(1.seconds)
        runCurrent()

        assertTrue(itemsBeforeRetry === viewModel.state.value.items)
        assertEquals(listOf<ChatEffect>(ChatEffect.ShowDecryptionError(MessageError.KeyUnavailable)), effects)
    }

    @Test
    fun aLatePeerRowOpensTheFirstCiphertextEvenWhenTheReadCursorStaysNull() = runTest(dispatcher) {
        val (row, key) = sealedIncoming()
        messages.peerKeys = listOf(key)
        conversations.conversation.value = AppResult.Success(preview().copy(peer = null, peerLastReadAt = null))
        val (viewModel, effects) = createViewModel()
        messages.timeline.emit(timeline(row))
        runCurrent()

        assertEquals(MessageBodyUi.Encrypted, (viewModel.state.value.items.filterIsInstance<MessageItemUi>().single()).body)
        assertEquals(listOf<ChatEffect>(ChatEffect.ShowDecryptionError(MessageError.KeyUnavailable)), effects)

        messages.participants = DirectMessageParticipants(UserId("me"), jane.id)
        conversations.conversation.value = AppResult.Success(preview().copy(peerLastReadAt = null))
        advanceUntilIdle()

        val reopenedBody = viewModel.state.value.items.filterIsInstance<MessageItemUi>().single().body
        assertEquals(
            "hello without a QR scan",
            (reopenedBody as? MessageBodyUi.Text)?.text,
            "Expected late peer resolution to open the message; body=$reopenedBody, effects=$effects, " +
                "peerKeyReadCounts=${messages.peerKeyReadCounts}, " +
                "participantAvailabilityReads=${messages.participantAvailabilityReads}",
        )
        assertEquals(1, effects.size)
    }

    @Test
    fun aVisibleChatRetriesAMissingFirstPinButPausesWhileOffline() = runTest(dispatcher) {
        val (row, key) = sealedIncoming()
        messages.participants = DirectMessageParticipants(UserId("me"), jane.id)
        conversations.conversation.value = AppResult.Success(preview())
        connectivity.isOnline.value = false
        val (viewModel, effects) = createViewModel()
        messages.timeline.emit(timeline(row))
        viewModel.onAction(ChatAction.VisibilityChanged(isVisible = true))
        runCurrent()
        assertEquals(MessageBodyUi.Encrypted, viewModel.state.value.items.filterIsInstance<MessageItemUi>().single().body)

        messages.peerKeys = listOf(key)
        advanceTimeBy(10.seconds)
        runCurrent()
        assertEquals(MessageBodyUi.Encrypted, viewModel.state.value.items.filterIsInstance<MessageItemUi>().single().body)

        connectivity.isOnline.value = true
        runCurrent()
        advanceTimeBy(1.seconds)
        runCurrent()
        val reopenedBody = viewModel.state.value.items.filterIsInstance<MessageItemUi>().single().body
        assertEquals(
            "hello without a QR scan",
            (reopenedBody as? MessageBodyUi.Text)?.text,
            "Expected an online first-contact retry to open the message; body=$reopenedBody, effects=$effects, " +
                "peerKeyReadCounts=${messages.peerKeyReadCounts}, " +
                "participantAvailabilityReads=${messages.participantAvailabilityReads}",
        )
        assertEquals(listOf<ChatEffect>(ChatEffect.ShowDecryptionError(MessageError.KeyUnavailable)), effects)
    }

    @Test
    fun aMismatchedSenderKeyDoesNotBecomeTrustedThroughTimedRetries() = runTest(dispatcher) {
        val (row, _) = sealedIncoming()
        messages.participants = DirectMessageParticipants(UserId("me"), jane.id)
        messages.peerKeys = listOf(CryptoPlatform().ensureIdentity().publicKey)
        conversations.conversation.value = AppResult.Success(preview())
        val (viewModel, effects) = createViewModel()
        messages.timeline.emit(timeline(row))
        viewModel.onAction(ChatAction.VisibilityChanged(isVisible = true))
        advanceUntilIdle()

        val initialRows = viewModel.state.value.items.filterIsInstance<MessageItemUi>()
        assertEquals(
            1,
            initialRows.size,
            "Expected the sealed row to remain visible; state=${viewModel.state.value}, " +
                "peerKeyReadCounts=${messages.peerKeyReadCounts}, " +
                "participantAvailabilityReads=${messages.participantAvailabilityReads}",
        )
        assertEquals(MessageBodyUi.Encrypted, initialRows.single().body)
        assertEquals(listOf<ChatEffect>(ChatEffect.ShowDecryptionError(MessageError.KeyUntrusted)), effects)
        advanceTimeBy(10.seconds)
        runCurrent()
        val rowsAfterRetries = viewModel.state.value.items.filterIsInstance<MessageItemUi>()
        assertEquals(
            1,
            rowsAfterRetries.size,
            "Expected the sealed row to remain visible after retries; state=${viewModel.state.value}, " +
                "peerKeyReadCounts=${messages.peerKeyReadCounts}, " +
                "participantAvailabilityReads=${messages.participantAvailabilityReads}",
        )
        assertEquals(MessageBodyUi.Encrypted, rowsAfterRetries.single().body)
        assertEquals(1, effects.size)
    }

    @Test
    fun missingConversationUpdatesOnlyAvailabilityState() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        val stateEmissions = mutableListOf<ChatUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { stateEmissions += it }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.availabilityState.collect {} }
        advanceUntilIdle()
        val emissionsBeforeUnavailable = stateEmissions.size

        conversations.conversation.value = AppResult.Success(null)
        messages.timeline.emit(timeline())
        advanceUntilIdle()

        assertTrue(viewModel.availabilityState.value.isUnavailable)
        assertEquals(emissionsBeforeUnavailable, stateEmissions.size)
    }

    @Test
    fun securityDialogUpdatesOnlySecurityState() = runTest(dispatcher) {
        cryptoPlatform.ensureIdentity()
        val peerKey = CryptoPlatform().ensureIdentity().publicKey
        val (viewModel, _) = createViewModel(
            encrypted = true,
            deviceKeys = FakeChatDeviceKeys(pinnedKey = peerKey),
        )
        val stateEmissions = mutableListOf<ChatUiState>()
        val securityEmissions = mutableListOf<ChatSecurityStateUi>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { stateEmissions += it }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.securityState.collect { securityEmissions += it }
        }
        conversations.conversation.value = AppResult.Success(preview())
        advanceUntilIdle()
        val emissionsBeforeOpening = stateEmissions.size

        viewModel.onAction(ChatAction.OpenSecurityDialog)
        advanceUntilIdle()

        assertTrue(viewModel.securityState.value.security?.isDialogVisible == true)
        assertTrue(securityEmissions.size > 1)
        assertEquals(emissionsBeforeOpening, stateEmissions.size)
    }

    @Test
    fun chatLoadsAndMarksMlsComparisonWithoutReusingLegacyTrustState() = runTest(dispatcher) {
        var verified = false
        var compareCalls = 0
        val repository = object : MlsDeviceComparisonRepository {
            private fun comparison() = MlsDeviceComparison(
                localDeviceId = "local-device",
                localKeyVersion = 1,
                localFingerprint = "SHA256:LOCAL",
                peerDeviceId = "peer-device",
                peerKeyVersion = 2,
                peerFingerprint = "SHA256:PEER",
                safetyNumber = "12345 23456 34567 45678 56789 67890 78901 89012 90123 01234 12345 23456",
                assuranceLabelKey = if (verified) "security.banner.verified" else "security.banner.first_contact",
                isVerified = verified,
                canMarkCompared = !verified,
            )

            override suspend fun compareWith(peerAccountId: String): AppResult<List<MlsDeviceComparison>, MlsDeviceComparisonFailure> {
                compareCalls++
                assertEquals("jane", peerAccountId)
                return AppResult.Success(listOf(comparison()))
            }

            override suspend fun markCompared(
                peerAccountId: String,
                peerDeviceId: String,
                peerKeyVersion: Int,
                peerFingerprint: String,
                safetyNumber: String,
            ): AppResult<Boolean, MlsDeviceComparisonFailure> {
                assertEquals("jane", peerAccountId)
                assertEquals("peer-device", peerDeviceId)
                assertEquals(2, peerKeyVersion)
                assertEquals("SHA256:PEER", peerFingerprint)
                assertEquals(comparison().safetyNumber, safetyNumber)
                verified = true
                return AppResult.Success(true)
            }
        }
        conversations.conversation.value = AppResult.Success(preview())
        val (viewModel, _) = createViewModel(mlsComparisonRepository = repository)
        advanceUntilIdle()

        viewModel.onAction(ChatAction.OpenMlsComparisonDialog)
        advanceUntilIdle()

        val firstContact = viewModel.securityState.value
        assertTrue(firstContact.isMlsComparisonDialogVisible)
        assertEquals("security.banner.first_contact", firstContact.mlsComparisons.single().assuranceLabelKey)
        assertFalse(firstContact.mlsComparisons.single().isVerified)
        assertNull(firstContact.security, "MLS assurance must not be inferred from the legacy chat trust state")

        val shown = firstContact.mlsComparisons.single()
        viewModel.onAction(
            ChatAction.MarkMlsDeviceCompared(
                peerDeviceId = shown.peerDeviceId,
                peerKeyVersion = shown.peerKeyVersion,
                peerFingerprint = shown.peerFingerprint,
                safetyNumber = shown.safetyNumber,
            ),
        )
        advanceUntilIdle()

        val compared = viewModel.securityState.value.mlsComparisons.single()
        assertEquals("security.banner.verified", compared.assuranceLabelKey)
        assertTrue(compared.isVerified)
        assertFalse(compared.canMarkCompared)
        assertEquals(2, compareCalls)
    }

    @Test
    fun mlsDirectoryFailureRemainsTypedAndDoesNotBecomeAnEmptyDeviceList() = runTest(dispatcher) {
        val repository = object : MlsDeviceComparisonRepository {
            override suspend fun compareWith(
                peerAccountId: String,
            ): AppResult<List<MlsDeviceComparison>, MlsDeviceComparisonFailure> =
                AppResult.Failure(MlsDeviceComparisonFailure.PeerDirectoryUnavailable)

            override suspend fun markCompared(
                peerAccountId: String,
                peerDeviceId: String,
                peerKeyVersion: Int,
                peerFingerprint: String,
                safetyNumber: String,
            ): AppResult<Boolean, MlsDeviceComparisonFailure> =
                AppResult.Failure(MlsDeviceComparisonFailure.Unexpected)
        }
        conversations.conversation.value = AppResult.Success(preview())
        val (viewModel, _) = createViewModel(mlsComparisonRepository = repository)
        advanceUntilIdle()

        viewModel.onAction(ChatAction.OpenMlsComparisonDialog)
        advanceUntilIdle()

        val state = viewModel.securityState.value
        assertTrue(state.isMlsComparisonsLoaded)
        assertTrue(state.mlsComparisons.isEmpty())
        assertEquals(MlsDeviceComparisonFailure.PeerDirectoryUnavailable, state.mlsComparisonFailure)
    }

    @Test
    fun scanningMlsNumberReportsMatchButNeverMarksThePairVerified() = runTest(dispatcher) {
        val number = "12345 23456 34567 45678 56789 67890 78901 89012 90123 01234 12345 23456"
        var markedCalls = 0
        val repository = object : MlsDeviceComparisonRepository {
            override suspend fun compareWith(peerAccountId: String): AppResult<List<MlsDeviceComparison>, MlsDeviceComparisonFailure> =
                AppResult.Success(
                    listOf(
                        MlsDeviceComparison(
                            localDeviceId = "local-device",
                            localKeyVersion = 1,
                            localFingerprint = "SHA256:LOCAL",
                            peerDeviceId = "peer-device",
                            peerKeyVersion = 2,
                            peerFingerprint = "SHA256:PEER",
                            safetyNumber = number,
                            assuranceLabelKey = "security.banner.first_contact",
                            isVerified = false,
                            canMarkCompared = true,
                        ),
                    ),
                )

            override suspend fun markCompared(
                peerAccountId: String,
                peerDeviceId: String,
                peerKeyVersion: Int,
                peerFingerprint: String,
                safetyNumber: String,
            ): AppResult<Boolean, MlsDeviceComparisonFailure> {
                markedCalls++
                return AppResult.Success(true)
            }
        }
        val scanner = ManualQrCodeScanner()
        conversations.conversation.value = AppResult.Success(preview())
        val (viewModel, effects) = createViewModel(
            qrCodeScanner = scanner,
            mlsComparisonRepository = repository,
        )
        advanceUntilIdle()
        viewModel.onAction(ChatAction.OpenMlsComparisonDialog)
        advanceUntilIdle()
        val comparison = viewModel.securityState.value.mlsComparisons.single()
        val scanAction = ChatAction.ScanMlsSafetyNumber(
            peerDeviceId = comparison.peerDeviceId,
            peerKeyVersion = comparison.peerKeyVersion,
            peerFingerprint = comparison.peerFingerprint,
            safetyNumber = comparison.safetyNumber,
            accentArgb = 0L,
            title = "Scan MLS number",
            subtitle = "Scan the peer device's screen",
            cancelLabel = "Cancel",
        )

        viewModel.onAction(scanAction)
        scanner.deliver("  ${number.replace(" ", "")}  ")
        advanceUntilIdle()
        assertTrue(effects.contains(ChatEffect.MlsSafetyNumberMatched))
        assertFalse(viewModel.securityState.value.mlsComparisons.single().isVerified)
        assertEquals(0, markedCalls, "A matching QR must not write the comparison ledger by itself")

        viewModel.onAction(scanAction)
        scanner.deliver(number.replaceFirst("12345", "54321"))
        advanceUntilIdle()
        assertTrue(effects.contains(ChatEffect.MlsSafetyNumberMismatch))
        assertEquals(0, markedCalls)
    }

    @Test
    fun sendingTrimsTheTextAndStopsTyping() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(ChatAction.InputChanged(text = "Hello"))
        runCurrent()
        viewModel.onAction(ChatAction.SendMessage("  Hello  "))
        runCurrent()

        assertEquals(listOf<MessageDraft>(MessageDraft.Text("Hello")), messages.sent)
        assertEquals(listOf(true, false), typing.signals)
        assertTrue(effects.isEmpty())
    }

    @Test
    fun aGroupMessageRecordsTheMembersItCallsByName() = runTest(dispatcher) {
        conversations.conversation.value = AppResult.Success(groupPreview(jane))
        messages.timeline.emit(timeline())
        val (viewModel, effects) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(ChatAction.SendMessage("Hi @Jane Doe, can you look?"))
        runCurrent()

        assertEquals(
            listOf<MessageDraft>(MessageDraft.Text("Hi @Jane Doe, can you look?", mentions = listOf(jane.id))),
            messages.sent,
        )
        assertTrue(effects.isEmpty())
    }

    @Test
    fun aDirectChatMentionsNobodyEvenWhenTheTextNamesThePeer() = runTest(dispatcher) {
        conversations.conversation.value = AppResult.Success(preview())
        messages.timeline.emit(timeline())
        val (viewModel, _) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(ChatAction.SendMessage("@Jane Doe, can you look?"))
        runCurrent()

        assertEquals(listOf<MessageDraft>(MessageDraft.Text("@Jane Doe, can you look?")), messages.sent)
    }

    @Test
    fun theMentionPickerOffersEveryOtherMemberOfAGroup() = runTest(dispatcher) {
        val me = UserProfile(id = UserId("me"), username = "me", displayName = "Me Myself")
        val group = groupPreview(me, jane)
        conversations.conversation.value = AppResult.Success(group)
        messages.timeline.emit(timeline())
        val (viewModel, _) = createViewModel(collectState = false)
        val stateEmissions = mutableListOf<ChatUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { stateEmissions += it }
        }
        advanceUntilIdle()

        assertEquals(listOf("jane"), viewModel.mentionCandidates.value.map { it.userId })
        assertEquals("Jane Doe", viewModel.mentionCandidates.value.single().insertName)
        val emissionsBeforeMemberProfileChange = stateEmissions.size

        conversations.conversation.value = AppResult.Success(
            group.copy(
                participants = group.participants.map { participant ->
                    if (participant.profile.id == jane.id) {
                        participant.copy(profile = jane.copy(displayName = "Jane Smith"))
                    } else {
                        participant
                    }
                },
            ),
        )
        advanceUntilIdle()

        assertEquals("Jane Smith", viewModel.mentionCandidates.value.single().insertName)
        assertEquals(emissionsBeforeMemberProfileChange, stateEmissions.size)

        // A direct chat has nobody else to call, so it offers no picker at all.
        conversations.conversation.value = AppResult.Success(preview())
        advanceUntilIdle()

        assertTrue(viewModel.mentionCandidates.value.isEmpty())
    }

    @Test
    fun peerBlockChangesOnlyTheBlockedComposerState() = runTest(dispatcher) {
        conversations.conversation.value = AppResult.Success(preview())
        messages.timeline.emit(timeline())
        val (viewModel, _) = createViewModel(collectState = false)
        val stateEmissions = mutableListOf<ChatUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { stateEmissions += it }
        }
        advanceUntilIdle()
        assertFalse(viewModel.isPeerBlocked.value)
        val emissionsBeforeBlockChange = stateEmissions.size

        friends.relationship.value = AppResult.Success(UserRelationship(isBlockedByMe = true))
        advanceUntilIdle()

        assertTrue(viewModel.isPeerBlocked.value)
        assertEquals(emissionsBeforeBlockChange, stateEmissions.size)
    }

    @Test
    fun muteStatusChangesOnlyTheConversationMuteState() = runTest(dispatcher) {
        conversations.conversation.value = AppResult.Success(preview())
        messages.timeline.emit(timeline())
        val (viewModel, _) = createViewModel(collectState = false)
        val stateEmissions = mutableListOf<ChatUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { stateEmissions += it }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.isMuted.collect {}
        }
        advanceUntilIdle()
        assertFalse(viewModel.isMuted.value)
        val emissionsBeforeMuteChange = stateEmissions.size

        conversations.conversation.value = AppResult.Success(
            preview(mutedUntil = Instant.parse("2026-10-08T13:00:00Z")),
        )
        advanceUntilIdle()

        assertTrue(viewModel.isMuted.value)
        assertEquals(emissionsBeforeMuteChange, stateEmissions.size)
    }

    @Test
    fun visibilityChangesOnlyTheScreenVisibilityFlow() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(collectState = false)
        val stateEmissions = mutableListOf<ChatUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { stateEmissions += it }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.isScreenVisible.collect {} }
        advanceUntilIdle()
        val emissionsBeforeVisibilityChange = stateEmissions.size

        viewModel.onAction(ChatAction.VisibilityChanged(isVisible = true))
        advanceUntilIdle()
        assertTrue(viewModel.isScreenVisible.value)
        assertEquals(emissionsBeforeVisibilityChange, stateEmissions.size)

        viewModel.onAction(ChatAction.VisibilityChanged(isVisible = false))
        advanceUntilIdle()
        assertFalse(viewModel.isScreenVisible.value)
        assertEquals(emissionsBeforeVisibilityChange, stateEmissions.size)
    }

    @Test
    fun archivedStatusChangesOnlyTheArchiveBannerState() = runTest(dispatcher) {
        conversations.conversation.value = AppResult.Success(preview())
        messages.timeline.emit(timeline())
        val (viewModel, _) = createViewModel(collectState = false)
        val stateEmissions = mutableListOf<ChatUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { stateEmissions += it }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.isArchived.collect {} }
        advanceUntilIdle()
        assertFalse(viewModel.isArchived.value)
        val emissionsBeforeArchiveChange = stateEmissions.size

        conversations.conversation.value = AppResult.Success(preview().copy(archivedAt = now))
        advanceUntilIdle()

        assertTrue(viewModel.isArchived.value)
        assertEquals(emissionsBeforeArchiveChange, stateEmissions.size)
    }

    @Test
    fun muteDialogVisibilityDoesNotEmitAggregateChatState() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(collectState = false)
        val stateEmissions = mutableListOf<ChatUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { stateEmissions += it }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.isMuteDialogVisible.collect {} }
        advanceUntilIdle()
        val emissionsBeforeDialog = stateEmissions.size

        viewModel.onAction(ChatAction.OpenMuteDialog)
        advanceUntilIdle()
        assertTrue(viewModel.isMuteDialogVisible.value)
        assertEquals(emissionsBeforeDialog, stateEmissions.size)

        viewModel.onAction(ChatAction.DismissMuteDialog)
        advanceUntilIdle()
        assertFalse(viewModel.isMuteDialogVisible.value)
        assertEquals(emissionsBeforeDialog, stateEmissions.size)
    }

    @Test
    fun chatDeletionDialogVisibilityDoesNotEmitAggregateChatState() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(collectState = false)
        val stateEmissions = mutableListOf<ChatUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { stateEmissions += it }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.chatDeletionDialog.collect {} }
        advanceUntilIdle()
        val emissionsBeforeDialog = stateEmissions.size

        viewModel.onAction(ChatAction.RequestChatDeletion)
        advanceUntilIdle()
        assertEquals(ChatDeletionDialogUi(isVisible = true), viewModel.chatDeletionDialog.value)
        assertEquals(emissionsBeforeDialog, stateEmissions.size)

        viewModel.onAction(ChatAction.DismissChatDeletion)
        advanceUntilIdle()
        assertEquals(ChatDeletionDialogUi(), viewModel.chatDeletionDialog.value)
        assertEquals(emissionsBeforeDialog, stateEmissions.size)
    }

    @Test
    fun replyModeChangesOnlyTheComposerModeFlow() = runTest(dispatcher) {
        val quoted = message(1)
        messages.timeline.emit(timeline(quoted))
        val (viewModel, _) = createViewModel(collectState = false)
        val stateEmissions = mutableListOf<ChatUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { stateEmissions += it }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.composerMode.collect {} }
        advanceUntilIdle()
        val emissionsBeforeReply = stateEmissions.size

        viewModel.onAction(ChatAction.StartReply(key(quoted)))
        advanceUntilIdle()

        assertTrue(viewModel.composerMode.value is ComposerModeUi.Replying)
        assertEquals(emissionsBeforeReply, stateEmissions.size)

        viewModel.onAction(ChatAction.CancelComposerMode)
        advanceUntilIdle()
        assertEquals(ComposerModeUi.Compose, viewModel.composerMode.value)
        assertEquals(emissionsBeforeReply, stateEmissions.size)
    }

    @Test
    fun aDraftIsWrittenOnceTypingPausesAndClearedWhenItIsSent() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(ChatAction.InputChanged(text = "Half a thought"))
        runCurrent()
        // Still typing: nothing is written yet.
        assertTrue(composerDrafts.writes.isEmpty())

        advanceTimeBy(DRAFT_PAUSE_MILLIS.milliseconds)
        runCurrent()
        assertEquals(listOf<ComposerDraft?>(ComposerDraft("Half a thought")), composerDrafts.writes.map { it.second })

        viewModel.onAction(ChatAction.SendMessage("Half a thought"))
        advanceUntilIdle()

        assertNull(composerDrafts.drafts[conversationId])
        assertEquals(listOf<ComposerDraft?>(ComposerDraft("Half a thought"), null), composerDrafts.writes.map { it.second })
    }

    @Test
    fun theRestoredReplyNamesItsSenderInAGroup() = runTest(dispatcher) {
        val quoted = message(1)
        composerDrafts.drafts[conversationId] = ComposerDraft(text = "Half a thought", replyTo = quoted.toReplyPreview())
        val (viewModel, _) = createViewModel()
        messages.timeline.emit(timeline(quoted))
        advanceUntilIdle()

        // Once the group's members are known, the bar says who is quoted.
        conversations.conversation.value = AppResult.Success(groupPreview(jane))
        advanceUntilIdle()

        val reply = (viewModel.composerMode.value as? ComposerModeUi.Replying)?.reply
        assertEquals("Jane Doe", reply?.senderName)
        assertEquals(quoted.id.value, reply?.messageId)
    }

    @Test
    fun theRestoredReplyFollowsTheMessageItQuotes() = runTest(dispatcher) {
        val quoted = message(1)
        composerDrafts.drafts[conversationId] = ComposerDraft(text = "Half a thought", replyTo = quoted.toReplyPreview())
        val (viewModel, _) = createViewModel()
        messages.timeline.emit(timeline(quoted))
        advanceUntilIdle()
        assertEquals("Message 1", (viewModel.composerMode.value as? ComposerModeUi.Replying)?.reply?.text)

        // The quoted message is edited: the bar above the field says what it says now.
        val edited = quoted.copy(content = MessageContent.Text("Message 1, fixed"))
        messages.timeline.emit(timeline(edited))
        advanceUntilIdle()
        assertEquals("Message 1, fixed", (viewModel.composerMode.value as? ComposerModeUi.Replying)?.reply?.text)

        // …and is deleted for everyone: the bar says that instead of quoting text nobody can read.
        val deleted = quoted.copy(content = MessageContent.Deleted)
        messages.timeline.emit(timeline(deleted))
        advanceUntilIdle()
        assertEquals(MessageKind.Deleted, (viewModel.composerMode.value as? ComposerModeUi.Replying)?.reply?.kind)
    }

    @Test
    fun cancellingAnEditGivesTheFieldBackToTheDraft() = runTest(dispatcher) {
        val quoted = message(1)
        val mine = message(2, sender = "me")
        composerDrafts.drafts[conversationId] = ComposerDraft(text = "Half a thought", replyTo = quoted.toReplyPreview())
        val (viewModel, effects) = createViewModel()
        messages.timeline.emit(timeline(quoted, mine))
        advanceUntilIdle()

        viewModel.onAction(ChatAction.StartEdit(mine.id.value))
        advanceUntilIdle()
        viewModel.onAction(ChatAction.CancelComposerMode)
        advanceUntilIdle()

        // The edited text was never a draft: the chat's own draft (and its quote) come back.
        assertEquals(ChatEffect.RestoreComposerDraft("Half a thought"), effects.last())
        val reply = (viewModel.composerMode.value as? ComposerModeUi.Replying)?.reply
        assertEquals(quoted.id.value, reply?.messageId)
        assertEquals(ComposerDraft(text = "Half a thought", replyTo = quoted.toReplyPreview()), composerDrafts.drafts[conversationId])
    }

    @Test
    fun leavingTheChatKeepsWhatWasJustTyped() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(ChatAction.InputChanged(text = "Half a thought"))
        // The screen goes away before the typing pause elapsed (back press, another app).
        viewModel.onAction(ChatAction.VisibilityChanged(isVisible = false))
        advanceUntilIdle()

        assertEquals(ComposerDraft("Half a thought"), composerDrafts.drafts[conversationId])
    }

    @Test
    fun theStoredDraftComesBackWhenTheChatOpens() = runTest(dispatcher) {
        val quoted = message(1)
        composerDrafts.drafts[conversationId] = ComposerDraft(text = "Half a thought", replyTo = quoted.toReplyPreview())
        val (viewModel, effects) = createViewModel()
        messages.timeline.emit(timeline(quoted))
        advanceUntilIdle()

        assertEquals(listOf<ChatEffect>(ChatEffect.RestoreComposerDraft("Half a thought")), effects)
        val mode = viewModel.composerMode.value as? ComposerModeUi.Replying
        assertEquals(quoted.id.value, mode?.reply?.messageId)

        // The field reports what it was given once: that is not typing and not a new draft.
        viewModel.onAction(ChatAction.InputChanged(text = "Half a thought"))
        advanceTimeBy(DRAFT_PAUSE_MILLIS.milliseconds)
        runCurrent()
        assertTrue(typing.signals.isEmpty())
        assertTrue(composerDrafts.writes.isEmpty())
    }

    @Test
    fun cancellingTheRestoredReplyKeepsTheTextButForgetsTheQuote() = runTest(dispatcher) {
        val quoted = message(1)
        composerDrafts.drafts[conversationId] = ComposerDraft(text = "Half a thought", replyTo = quoted.toReplyPreview())
        val (viewModel, _) = createViewModel()
        messages.timeline.emit(timeline(quoted))
        advanceUntilIdle()

        viewModel.onAction(ChatAction.CancelComposerMode)
        advanceTimeBy(DRAFT_PAUSE_MILLIS.milliseconds)
        runCurrent()

        assertEquals(ComposerDraft(text = "Half a thought", replyTo = null), composerDrafts.drafts[conversationId])
    }

    @Test
    fun stickerAssetUpdatesDoNotEmitAggregateChatState() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(collectState = false)
        val stateEmissions = mutableListOf<ChatUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { stateEmissions += it }
        }
        viewModel.onAction(ChatAction.VisibilityChanged(isVisible = true))
        advanceUntilIdle()
        val emissionsBeforeAssetLoad = stateEmissions.size

        viewModel.onAction(
            ChatAction.LoadStickerAsset(
                messageKey = "sticker-message",
                source = MediaSource.Local("/stickers/animated.webp"),
            ),
        )
        advanceUntilIdle()

        assertFalse(viewModel.stickerAssets.value.single().isLoading)
        assertEquals(emissionsBeforeAssetLoad, stateEmissions.size)
    }

    @Test
    fun visibleStickerBytesAreCachedAcrossRowRecyclingAndReleasedWhenChatHides() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        val source: MediaSource = MediaSource.Local("/stickers/animated.webp")
        val expectedBytes = byteArrayOf(1, 2, 3)

        viewModel.onAction(ChatAction.VisibilityChanged(isVisible = true))
        viewModel.onAction(ChatAction.LoadStickerAsset(messageKey = "sticker-message", source = source))
        advanceUntilIdle()

        assertEquals(listOf(source), media.loadedImages)
        val asset = viewModel.stickerAssets.value.single()
        assertFalse(asset.isLoading)
        assertContentEquals(expectedBytes, assertNotNull(asset.mediaBytes))

        viewModel.onAction(ChatAction.UnloadStickerAsset(messageKey = "sticker-message"))
        advanceUntilIdle()
        assertTrue(viewModel.stickerAssets.value.isEmpty())

        viewModel.onAction(ChatAction.LoadStickerAsset(messageKey = "sticker-message", source = source))
        advanceUntilIdle()
        assertEquals(listOf(source), media.loadedImages)

        viewModel.onAction(ChatAction.VisibilityChanged(isVisible = false))
        advanceUntilIdle()
        assertTrue(viewModel.stickerAssets.value.isEmpty())
        assertFalse(viewModel.isScreenVisible.value)

        // Hiding the chat releases the bounded cache, so returning reloads the source once.
        viewModel.onAction(ChatAction.VisibilityChanged(isVisible = true))
        viewModel.onAction(ChatAction.LoadStickerAsset(messageKey = "sticker-message", source = source))
        advanceUntilIdle()
        assertEquals(listOf(source, source), media.loadedImages)
        viewModel.onAction(ChatAction.VisibilityChanged(isVisible = false))
        advanceUntilIdle()
    }

    @Test
    fun stickerPackCanBeCreatedImportedAndSelectedForSending() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel(collectState = false)
        val stateEmissions = mutableListOf<ChatUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { stateEmissions += it }
        }
        advanceUntilIdle()

        viewModel.onAction(ChatAction.CreateStickerPack("  WhatsApp favorites  "))
        advanceUntilIdle()
        val pack = viewModel.stickerLibrary.value.packs.single()
        assertEquals("WhatsApp favorites", pack.name)
        assertEquals(pack.id, viewModel.activeStickerPackId.value)
        val emissionsBeforeSelection = stateEmissions.size

        viewModel.onAction(ChatAction.SelectStickerPack("another-pack"))
        advanceUntilIdle()
        assertEquals("another-pack", viewModel.activeStickerPackId.value)
        assertEquals(emissionsBeforeSelection, stateEmissions.size)
        viewModel.onAction(ChatAction.SelectStickerPack(pack.id))
        advanceUntilIdle()

        val sticker = photo(4).copy(name = "thumb.webp", mimeType = "image/webp")
        viewModel.onAction(ChatAction.ImportStickerFiles(pack.id, listOf(sticker)))
        advanceUntilIdle()
        assertEquals("thumb.webp", viewModel.stickerLibrary.value.packs.single().stickers.single().name)

        val item = viewModel.stickerLibrary.value.packs.single().stickers.single()
        viewModel.onAction(ChatAction.SendSticker(MessageDraft.UploadedSticker(item.toLocalFile())))
        runCurrent()
        assertEquals(listOf<MessageDraft>(MessageDraft.UploadedSticker(item.toLocalFile())), messages.sent)
        assertEquals(listOf<ChatEffect>(ChatEffect.StickersImported(count = 1, skipped = 0)), effects)
    }

    @Test
    fun sendingAStickerRemembersItAmongTheRecentOnesUntilItIsGone() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        advanceUntilIdle()
        viewModel.onAction(ChatAction.CreateStickerPack("Faces"))
        advanceUntilIdle()
        val pack = viewModel.stickerLibrary.value.packs.single()
        viewModel.onAction(ChatAction.ImportStickerFiles(pack.id, listOf(photo(1), photo(2))))
        advanceUntilIdle()
        val first = viewModel.stickerLibrary.value.packs.single().stickers.first()
        val firstRef = StickerRef.Library(pack.id, first.id)

        viewModel.onAction(ChatAction.SendSticker(MessageDraft.UploadedSticker(first.toLocalFile()), firstRef))
        advanceUntilIdle()
        viewModel.onAction(ChatAction.SendSticker(MessageDraft.BundledSticker("wave"), StickerRef.Bundled("wave")))
        advanceUntilIdle()

        // Newest first; the message itself went out as before.
        assertEquals(listOf(StickerRef.Bundled("wave"), firstRef), viewModel.stickerLibrary.value.recents)
        assertEquals(2, messages.sent.size)

        // A sticker removed from its pack leaves the recent ones with it.
        viewModel.onAction(ChatAction.RemoveSticker(pack.id, first.id))
        advanceUntilIdle()
        assertEquals(listOf<StickerRef>(StickerRef.Bundled("wave")), viewModel.stickerLibrary.value.recents)
        assertEquals(ChatEffect.StickerRemoved, effects.last())
    }

    @Test
    fun renamingAPackChangesItsNameAndReportsABlankOne() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        advanceUntilIdle()
        viewModel.onAction(ChatAction.CreateStickerPack("Faces"))
        advanceUntilIdle()
        val pack = viewModel.stickerLibrary.value.packs.single()

        viewModel.onAction(ChatAction.RenameStickerPack(pack.id, "  Reactions "))
        advanceUntilIdle()
        assertEquals("Reactions", viewModel.stickerLibrary.value.packs.single().name)
        assertTrue(effects.isEmpty())

        viewModel.onAction(ChatAction.RenameStickerPack(pack.id, "   "))
        advanceUntilIdle()
        assertEquals(ChatEffect.ShowStickerLibraryError(StickerLibraryError.InvalidPackName), effects.single())
    }

    @Test
    fun aDelayedBackupUpdatesOnlyTheStickerLibraryState() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(collectState = false)
        val stateEmissions = mutableListOf<ChatUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { stateEmissions += it }
        }
        advanceUntilIdle()
        val emissionsBeforeBackupStatus = stateEmissions.size
        val delayed = StickerBackupStatus.Delayed(
            pendingChanges = 2,
            reason = StickerBackupDelayReason.Offline,
        )
        backup.status.value = delayed
        advanceUntilIdle()

        assertEquals(delayed, viewModel.stickerLibrary.value.backupStatus)
        assertEquals(emissionsBeforeBackupStatus, stateEmissions.size)

        viewModel.onAction(ChatAction.RetryStickerBackup)
        assertEquals(1, backup.requestCount)
    }

    @Test
    fun connectivityChangesOnlyTheConnectivityState() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(collectState = false)
        val stateEmissions = mutableListOf<ChatUiState>()
        val offlineUpdates = mutableListOf<Boolean>()
        val collectorDispatcher = UnconfinedTestDispatcher(testScheduler)
        backgroundScope.launch(collectorDispatcher) { viewModel.state.collect { stateEmissions += it } }
        backgroundScope.launch(collectorDispatcher) { viewModel.isOffline.collect { offlineUpdates += it } }
        advanceUntilIdle()
        val emissionsBeforeConnectivityChange = stateEmissions.size

        connectivity.isOnline.value = false
        advanceUntilIdle()

        assertTrue(viewModel.isOffline.value)
        assertEquals(emissionsBeforeConnectivityChange, stateEmissions.size)
        assertEquals(listOf(false, true), offlineUpdates)

        connectivity.isOnline.value = true
        advanceUntilIdle()

        assertFalse(viewModel.isOffline.value)
        assertEquals(emissionsBeforeConnectivityChange, stateEmissions.size)
        assertEquals(listOf(false, true, false), offlineUpdates)
    }

    @Test
    fun aReceivedStickerIsKeptInAPackInItsOwnFormat() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        advanceUntilIdle()
        viewModel.onAction(ChatAction.CreateStickerPack("Kept"))
        advanceUntilIdle()
        val pack = viewModel.stickerLibrary.value.packs.single()
        val gif = ImageKodec.encodeGif(KiteBitmap(2, 2, IntArray(4) { 0xFF2BAA55.toInt() }))
        media.imageBytesResult = AppResult.Success(gif)
        val source = MediaSource.Remote("stickers/received.gif")

        viewModel.onAction(ChatAction.SaveStickerToPack(pack.id, source, "received.gif"))
        advanceUntilIdle()

        assertEquals(
            listOf(FakeStickerLibraryRepository.SavedSticker(pack.id, "received.gif", "image/gif", gif.size)),
            stickers.savedStickers,
        )
        assertEquals(ChatEffect.StickerAddedToPack("Kept"), effects.last())
        assertEquals(pack.id, viewModel.activeStickerPackId.value)

        // Bytes that are not an image the library can hold are refused before anything is written.
        media.imageBytesResult = AppResult.Success(byteArrayOf(1, 2, 3))
        viewModel.onAction(ChatAction.SaveStickerToPack(pack.id, source, "noise.bin"))
        advanceUntilIdle()
        assertEquals(1, stickers.savedStickers.size)
        assertEquals(ChatEffect.ShowStickerLibraryError(StickerLibraryError.UnsupportedFile), effects.last())
    }

    @Test
    fun choosingPhotoOpensTheEditorWithoutSavingUntilConfirmed() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(collectState = false)
        val stateEmissions = mutableListOf<ChatUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { stateEmissions += it }
        }
        advanceUntilIdle()
        viewModel.onAction(ChatAction.CreateStickerPack("Photo edits"))
        advanceUntilIdle()
        val pack = viewModel.stickerLibrary.value.packs.single()
        val emissionsBeforeEditorOpen = stateEmissions.size

        viewModel.onAction(ChatAction.CreateStickerFromPhoto(pack.id, photo(4)))
        advanceUntilIdle()

        assertEquals(pack.id, viewModel.stickerEditor.value?.packId)
        assertContentEquals(byteArrayOf(1, 2, 3), viewModel.stickerEditor.value?.sourceBytes)
        assertTrue(viewModel.stickerLibrary.value.packs.single().stickers.isEmpty())
        assertEquals(emissionsBeforeEditorOpen, stateEmissions.size)

        viewModel.onAction(ChatAction.CancelStickerEditor)
        runCurrent()
        assertEquals(null, viewModel.stickerEditor.value)
        assertEquals(emissionsBeforeEditorOpen, stateEmissions.size)
    }

    @Test
    fun automaticCutoutHandsTheEditorItsResultAndReportsAFailure() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        advanceUntilIdle()
        viewModel.onAction(ChatAction.CreateStickerPack("Photo edits"))
        advanceUntilIdle()
        val pack = viewModel.stickerLibrary.value.packs.single()
        viewModel.onAction(ChatAction.CreateStickerFromPhoto(pack.id, photo(4)))
        advanceUntilIdle()
        assertEquals(true, viewModel.stickerEditor.value?.canAutoCutout)

        stickers.cutoutResult = AppResult.Success(byteArrayOf(9, 9))
        viewModel.onAction(ChatAction.RemoveStickerBackground)
        advanceUntilIdle()

        val editor = viewModel.stickerEditor.value
        assertEquals(false, editor?.isCuttingOut)
        assertEquals(1, editor?.cutout?.revision)
        assertContentEquals(byteArrayOf(9, 9), editor?.cutout?.pngBytes)
        assertTrue(effects.isEmpty())

        stickers.cutoutResult = AppResult.Failure(StickerLibraryError.ProcessingFailed)
        viewModel.onAction(ChatAction.RemoveStickerBackground)
        advanceUntilIdle()

        // The failure is reported; the earlier result stays for the editor to keep using.
        assertEquals(1, viewModel.stickerEditor.value?.cutout?.revision)
        assertEquals(ChatEffect.ShowStickerLibraryError(StickerLibraryError.ProcessingFailed), effects.last())
    }

    @Test
    fun blankMessageShowsAnError() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()

        viewModel.onAction(ChatAction.SendMessage("   "))
        advanceUntilIdle()

        assertTrue(messages.sent.isEmpty())
        assertEquals(listOf<ChatEffect>(ChatEffect.ShowMessageError(MessageError.Blank)), effects)
    }

    @Test
    fun unreadMessagesAreMarkedAsReadOnlyWhileVisible() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        conversations.conversation.value = AppResult.Success(preview(unreadCount = 2))
        messages.timeline.emit(timeline(message(2), message(1)))
        advanceUntilIdle()
        assertTrue(conversations.markedAsRead.isEmpty())

        viewModel.onAction(ChatAction.VisibilityChanged(isVisible = true))
        advanceTimeBy(1.seconds)

        assertEquals(listOf(MessageId("id-2")), conversations.markedAsRead)
    }

    @Test
    fun failedLoadOfOlderMessagesIsReported() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel(collectState = false)
        val stateEmissions = mutableListOf<ChatUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { stateEmissions += it }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.pagingState.collect {} }
        advanceUntilIdle()
        messages.olderResult = AppResult.Failure(MessageError.Network)
        val emissionsBeforePaging = stateEmissions.size

        viewModel.onAction(ChatAction.LoadOlderMessages)
        advanceUntilIdle()

        assertEquals(1, messages.olderLoads)
        assertEquals(LoadMoreStatus.Failed, viewModel.pagingState.value.loadOlderStatus)
        assertEquals(emissionsBeforePaging, stateEmissions.size)
        assertEquals(listOf<ChatEffect>(ChatEffect.ShowMessageError(MessageError.Network)), effects)

        // A failure stops automatic loading (no request loop); only an explicit retry asks again.
        viewModel.onAction(ChatAction.LoadOlderMessages)
        advanceUntilIdle()
        assertEquals(1, messages.olderLoads)

        messages.olderResult = AppResult.Success(Unit)
        viewModel.onAction(ChatAction.RetryLoadOlderMessages)
        advanceUntilIdle()
        assertEquals(2, messages.olderLoads)
        assertEquals(LoadMoreStatus.Idle, viewModel.pagingState.value.loadOlderStatus)
        assertEquals(emissionsBeforePaging, stateEmissions.size)
    }

    @Test
    fun offlineStateIsShown() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        advanceUntilIdle()
        assertFalse(viewModel.isOffline.value)

        connectivity.isOnline.value = false
        advanceUntilIdle()

        assertTrue(viewModel.isOffline.value)
    }

    @Test
    fun retryAndDeleteGoToTheRepository() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()

        viewModel.onAction(ChatAction.RetryMessage("client-1"))
        viewModel.onAction(ChatAction.DeleteMessage("client-2"))

        assertEquals(listOf(ClientMessageId("client-1")), messages.retried)
        assertEquals(listOf(ClientMessageId("client-2")), messages.discarded)
    }

    @Test
    fun retryOfAnUnconfirmedEncryptedAttemptExplainsWhyItCannotBeSentAgain() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        messages.timeline.emit(
            AppResult.Success(
                MessageTimeline(
                    viewerId = UserId("me"),
                    messages = emptyList(),
                    outgoing = listOf(
                        OutgoingMessage(
                            clientId = ClientMessageId("uncertain-id"),
                            conversationId = conversationId,
                            content = MessageContent.Text("Maybe delivered"),
                            createdAt = now,
                            status = OutgoingMessageStatus.Failed(MessageError.ConfirmationUnknown),
                        ),
                    ),
                    isLoaded = true,
                ),
            ),
        )
        runCurrent()

        viewModel.onAction(ChatAction.RetryMessage("uncertain-id"))
        runCurrent()

        assertTrue(messages.retried.isEmpty())
        assertEquals(
            listOf<ChatEffect>(ChatEffect.ShowMessageError(MessageError.ConfirmationUnknown)),
            effects.filterIsInstance<ChatEffect.ShowMessageError>(),
        )
    }

    @Test
    fun aChoiceMadeWhileTheEarlierVoteIsOnItsWayIsSentAfterItLatestOnly() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(collectState = false)
        val stateEmissions = mutableListOf<ChatUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { stateEmissions += it }
        }
        conversations.conversation.value = AppResult.Success(preview())
        messages.timeline.emit(timeline(message(1)))
        advanceUntilIdle()
        val emissionsBeforeVote = stateEmissions.size
        val gate = CompletableDeferred<Unit>()
        messages.voteGate = gate
        val poll = MessageId("poll")

        viewModel.onAction(ChatAction.VoteOnPoll(poll.value, persistentListOf("a")))
        runCurrent()
        viewModel.onAction(ChatAction.VoteOnPoll(poll.value, persistentListOf("b")))
        viewModel.onAction(ChatAction.VoteOnPoll(poll.value, persistentListOf("a", "b")))
        advanceUntilIdle()

        assertEquals(listOf(poll.value), viewModel.votingPollIds.value)
        assertEquals(emissionsBeforeVote, stateEmissions.size)
        assertTrue(messages.votes.isEmpty())

        messages.voteGate = null
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(poll to listOf("a"), poll to listOf("a", "b")), messages.votes)
        assertTrue(viewModel.votingPollIds.value.isEmpty())
        assertEquals(emissionsBeforeVote, stateEmissions.size)
    }

    @Test
    fun aRefusedVoteIsReportedAndDropsWhatWaitedBehindIt() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        conversations.conversation.value = AppResult.Success(preview())
        messages.timeline.emit(timeline(message(1)))
        val gate = CompletableDeferred<Unit>()
        messages.voteGate = gate
        messages.actionResult = AppResult.Failure(MessageError.Network)

        viewModel.onAction(ChatAction.VoteOnPoll("poll", persistentListOf("a")))
        runCurrent()
        viewModel.onAction(ChatAction.VoteOnPoll("poll", persistentListOf("b")))
        messages.voteGate = null
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(MessageId("poll") to listOf("a")), messages.votes)
        assertEquals(
            listOf(ChatEffect.ShowMessageError(MessageError.Network)),
            effects.filterIsInstance<ChatEffect.ShowMessageError>(),
        )
        assertTrue(viewModel.votingPollIds.value.isEmpty())
    }

    private fun photo(n: Int) = LocalFile(uri = "/picked/$n.jpg", name = "$n.jpg", sizeBytes = 1_000, mimeType = "image/jpeg")

    private val video = LocalFile(uri = "/picked/clip.mp4", name = "clip.mp4", sizeBytes = 5_000, mimeType = "video/mp4")

    /** A device that reduces every video before it is sent, as the phones do (ADR 0028). */
    private object AlwaysCompressing : VideoCompressor {
        override val isSupported: Boolean = true
    }

    private val pdf = LocalFile(uri = "/picked/cv.pdf", name = "cv.pdf", sizeBytes = 2_000, mimeType = "application/pdf")

    @Test
    fun pickedFilesAreSentAsAlbumThenOnePerFileWithTheTextAsFirstCaption() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()

        viewModel.onAction(ChatAction.AttachFiles(listOf(photo(1), video, photo(2)), source = AttachSource.Media))
        viewModel.onAction(ChatAction.AttachFiles(listOf(pdf), source = AttachSource.Documents))
        runCurrent()
        assertEquals(4, viewModel.stagedAttachments.value.attachments.size)

        viewModel.onAction(ChatAction.SendMessage(" Holiday "))
        runCurrent()

        assertEquals(
            listOf(
                MessageDraft.Images(listOf(photo(1), photo(2)), caption = "Holiday"),
                MessageDraft.Video(video),
                MessageDraft.Document(pdf),
            ),
            messages.sent,
        )
        assertTrue(viewModel.stagedAttachments.value.attachments.isEmpty())
        assertTrue(effects.isEmpty())
    }

    @Test
    fun photoPickedAsDocumentIsSentAsAFile() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()

        viewModel.onAction(ChatAction.AttachFiles(listOf(photo(1)), source = AttachSource.Documents))
        viewModel.onAction(ChatAction.SendMessage(""))
        runCurrent()

        assertEquals(listOf<MessageDraft>(MessageDraft.Document(photo(1))), messages.sent)
    }

    @Test
    fun attachingSkipsDuplicatesAndStopsAtTheLimit() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()

        viewModel.onAction(ChatAction.AttachFiles(List(8) { photo(it) }, source = AttachSource.Media))
        viewModel.onAction(ChatAction.AttachFiles(List(5) { photo(it + 6) }, source = AttachSource.Media))
        runCurrent()

        assertEquals(MessageLimits.MAX_IMAGES, viewModel.stagedAttachments.value.attachments.size)
        assertEquals((0 until MessageLimits.MAX_IMAGES).map { "/picked/$it.jpg" }, viewModel.stagedAttachments.value.attachments.map { it.key })
        assertEquals(listOf<ChatEffect>(ChatEffect.ShowMessageError(MessageError.TooManyFiles(MessageLimits.MAX_IMAGES))), effects)
    }

    @Test
    fun tooLargeAndUnreadableFilesAreReported() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        val huge = photo(9).copy(uri = "/picked/huge.jpg", sizeBytes = MessageLimits.MAX_FILE_BYTES + 1)

        viewModel.onAction(ChatAction.AttachFiles(listOf(huge, video), source = AttachSource.Media, unreadableCount = 1))
        runCurrent()

        assertEquals(listOf(video.uri), viewModel.stagedAttachments.value.attachments.map { it.key })
        assertEquals(listOf<ChatEffect>(ChatEffect.ShowMessageError(MessageError.FileTooLarge(MessageLimits.MAX_FILE_BYTES))), effects)
    }

    @Test
    fun aVideoTooLargeForADeviceThatCannotReduceItSaysSo() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        val huge = video.copy(uri = "/picked/huge.mp4", sizeBytes = MessageLimits.MAX_FILE_BYTES + 1)

        viewModel.onAction(ChatAction.AttachFiles(listOf(huge), source = AttachSource.Media))
        runCurrent()

        assertTrue(viewModel.stagedAttachments.value.attachments.isEmpty())
        assertFalse(viewModel.stagedAttachments.value.hasUnsendableVideo)
        assertEquals(
            listOf<ChatEffect>(ChatEffect.ShowMessageError(MessageError.VideoTooLargeAsPicked(MessageLimits.MAX_FILE_BYTES))),
            effects,
        )
    }

    @Test
    fun aDeviceThatReducesVideosStagesAVideoOverTheFileLimit() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel(compressor = AlwaysCompressing)
        val large = video.copy(uri = "/picked/large.mp4", sizeBytes = MessageLimits.MAX_FILE_BYTES + 1)

        viewModel.onAction(ChatAction.AttachFiles(listOf(large), source = AttachSource.Media))
        runCurrent()

        assertEquals(listOf(large.uri), viewModel.stagedAttachments.value.attachments.map { it.key })
        assertTrue(viewModel.deviceCapabilities.value.canCompressVideos)
        // Nothing was read of it, so the picked size is all there is: the composer holds the send
        // back with a reason instead of letting it fail after the tap (ADR 0044 §4).
        assertTrue(viewModel.stagedAttachments.value.hasUnsendableVideo)
        assertTrue(effects.isEmpty())
    }

    @Test
    fun removedAttachmentIsNotSent() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        viewModel.onAction(ChatAction.AttachFiles(listOf(photo(1), photo(2)), source = AttachSource.Media))

        viewModel.onAction(ChatAction.RemoveAttachment(photo(1).uri))
        viewModel.onAction(ChatAction.SendMessage(""))
        runCurrent()

        assertEquals(listOf<MessageDraft>(MessageDraft.Images(listOf(photo(2)))), messages.sent)
    }

    @Test
    fun pickedPhotosOpenTheMediaEditorOnTheFirstOfThem() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()

        viewModel.onAction(ChatAction.AttachFiles(listOf(pdf), source = AttachSource.Documents))
        runCurrent()
        assertNull(viewModel.mediaEditor.value)

        viewModel.onAction(ChatAction.AttachFiles(listOf(photo(1), photo(2)), source = AttachSource.Media))
        runCurrent()
        assertEquals(photo(1).uri, viewModel.mediaEditor.value?.focusKey)

        // Files added while it is open move it to the first new one.
        viewModel.onAction(ChatAction.AttachFiles(listOf(video), source = AttachSource.Media))
        runCurrent()
        assertEquals(video.uri, viewModel.mediaEditor.value?.focusKey)

        viewModel.onAction(ChatAction.CloseMediaEditor)
        runCurrent()
        assertNull(viewModel.mediaEditor.value)
        assertEquals(4, viewModel.stagedAttachments.value.attachments.size)
    }

    @Test
    fun mediaEditorClosesWithTheLastPhotoAndOnSend() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        viewModel.onAction(ChatAction.AttachFiles(listOf(photo(1), photo(2)), source = AttachSource.Media))

        viewModel.onAction(ChatAction.RemoveAttachment(photo(1).uri))
        runCurrent()
        assertNotNull(viewModel.mediaEditor.value)

        viewModel.onAction(ChatAction.RemoveAttachment(photo(2).uri))
        runCurrent()
        assertNull(viewModel.mediaEditor.value)

        viewModel.onAction(ChatAction.AttachFiles(listOf(photo(3)), source = AttachSource.Media))
        viewModel.onAction(ChatAction.SendMessage(""))
        runCurrent()
        assertNull(viewModel.mediaEditor.value)
    }

    @Test
    fun stagedFilesCanBeReorderedAndOpenedInTheEditor() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(collectState = false)
        val stateEmissions = mutableListOf<ChatUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { stateEmissions += it }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.stagedAttachments.collect {} }
        advanceUntilIdle()
        val emissionsBeforeStaging = stateEmissions.size
        viewModel.onAction(ChatAction.AttachFiles(listOf(photo(1), photo(2), photo(3)), source = AttachSource.Media))
        viewModel.onAction(ChatAction.CloseMediaEditor)
        viewModel.onAction(ChatAction.MoveAttachment(photo(3).uri, toIndex = 0))
        runCurrent()
        val expectedOrder = listOf(photo(3).uri, photo(1).uri, photo(2).uri)
        assertEquals(expectedOrder, viewModel.stagedAttachments.value.attachments.map { it.key })
        assertEquals(emissionsBeforeStaging, stateEmissions.size)

        val emissionsBeforeEditorOpen = stateEmissions.size
        viewModel.onAction(ChatAction.OpenMediaEditor(photo(2).uri))
        runCurrent()

        assertEquals(listOf(photo(3).uri, photo(1).uri, photo(2).uri), viewModel.stagedAttachments.value.attachments.map { it.key })
        assertEquals(photo(2).uri, viewModel.mediaEditor.value?.focusKey)
        assertEquals(emissionsBeforeEditorOpen, stateEmissions.size)
    }

    @Test
    fun editedPhotosAreSentAsRenderedInTheQualityChosen() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        val rendered = LocalFile(uri = "/edited/1.jpg", name = "1.jpg", sizeBytes = 900, mimeType = "image/jpeg")
        val edits = ImageEditsUi(quarterTurns = 1)
        viewModel.onAction(ChatAction.AttachFiles(listOf(photo(1), photo(2)), source = AttachSource.Media))

        viewModel.onAction(ChatAction.ApplyImageEdits(photo(1).uri, edits, rendered))
        viewModel.onAction(ChatAction.SetAttachmentQuality(photo(2).uri, MediaQuality.High))
        runCurrent()
        val edited = viewModel.stagedAttachments.value.attachments.first()
        assertEquals(photo(1).uri, edited.key)
        assertEquals(rendered, edited.file)
        assertEquals(photo(1), edited.source)
        assertEquals(edits, edited.edits)

        viewModel.onAction(ChatAction.ClearImageEdits(photo(2).uri))
        viewModel.onAction(ChatAction.SendMessage(""))
        runCurrent()

        assertEquals(
            listOf<MessageDraft>(
                MessageDraft.Images(listOf(rendered, photo(2)), qualities = mapOf(photo(2).uri to MediaQuality.High)),
            ),
            messages.sent,
        )
    }

    @Test
    fun voiceRecordingIsSentWhenFinished() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()

        viewModel.onAction(ChatAction.StartRecording)
        runCurrent()
        recorder.levels.emit(0.5f)
        runCurrent()
        assertEquals(listOf(0.5f), viewModel.recording.value?.levels?.toList())

        viewModel.onAction(ChatAction.StopRecording(send = true))
        runCurrent()

        assertEquals(null, viewModel.recording.value)
        assertEquals(listOf<MessageDraft>(MessageDraft.VoiceNote(recorder.recording)), messages.sent)
        assertTrue(effects.isEmpty())
    }

    @Test
    fun tooShortVoiceRecordingIsDiscarded() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        recorder.recording = recorder.recording.copy(durationMillis = 300)

        viewModel.onAction(ChatAction.StartRecording)
        runCurrent()
        viewModel.onAction(ChatAction.StopRecording(send = true))
        runCurrent()

        assertTrue(messages.sent.isEmpty())
        assertEquals(listOf(recorder.recording), recorder.discarded)
        assertEquals(listOf<ChatEffect>(ChatEffect.ShowRecordingError(RecordingError.TooShort)), effects)
    }

    @Test
    fun leavingTheScreenCancelsTheRecording() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        viewModel.onAction(ChatAction.StartRecording)
        runCurrent()
        assertTrue(recorder.isRecording)

        viewModel.onAction(ChatAction.VisibilityChanged(isVisible = false))
        runCurrent()

        assertFalse(recorder.isRecording)
        assertTrue(messages.sent.isEmpty())
    }

    @Test
    fun deniedMicrophoneIsReported() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()

        viewModel.onAction(ChatAction.MicrophonePermissionDenied)
        runCurrent()

        assertEquals(listOf<ChatEffect>(ChatEffect.ShowRecordingError(RecordingError.PermissionDenied)), effects)
    }

    @Test
    fun voiceMessageIsPlayedFromItsUrl() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()

        viewModel.onAction(ChatAction.PrepareAudio(key = "m1", source = MediaSource.Remote("c/u/1/0.m4a")))
        runCurrent()

        assertEquals(listOf<ChatEffect>(ChatEffect.PlayAudio(key = "m1", uri = "https://storage.test/signed")), effects)
    }

    @Test
    fun unplayableVoiceMessageIsReported() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        media.playbackResult = AppResult.Failure(MediaError.Network)

        viewModel.onAction(ChatAction.PrepareAudio(key = "m1", source = MediaSource.Remote("c/u/1/0.m4a")))
        runCurrent()

        assertEquals(listOf<ChatEffect>(ChatEffect.AudioUnavailable(key = "m1", error = MediaError.Network)), effects)
    }

    @Test
    fun openingDocumentIndicatorDoesNotEmitAggregateChatState() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(collectState = false)
        val stateEmissions = mutableListOf<ChatUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { stateEmissions += it }
        }
        advanceUntilIdle()
        val emissionsBeforeOpening = stateEmissions.size
        val downloadGate = CompletableDeferred<Unit>()
        mediaFiles.downloadGate = downloadGate

        viewModel.onAction(
            ChatAction.OpenDocument(
                key = "document-message",
                source = MediaSource.Remote("c/u/1/0.pdf"),
                fileName = "cv.pdf",
            ),
        )
        runCurrent()

        assertEquals("document-message", viewModel.openingDocumentKey.value)
        assertEquals(emissionsBeforeOpening, stateEmissions.size)

        downloadGate.complete(Unit)
        advanceUntilIdle()

        assertNull(viewModel.openingDocumentKey.value)
        assertEquals(emissionsBeforeOpening, stateEmissions.size)
    }

    @Test
    fun documentIsDownloadedOnceAndOpened() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        val source = MediaSource.Remote("c/u/1/0.pdf")

        viewModel.onAction(ChatAction.OpenDocument(key = "m1", source = source, fileName = "cv.pdf"))
        viewModel.onAction(ChatAction.OpenDocument(key = "m1", source = source, fileName = "cv.pdf")) // Ignored: already opening.
        runCurrent()

        assertEquals(listOf("c/u/1/0.pdf"), mediaFiles.downloads)
        assertEquals(listOf<ChatEffect>(ChatEffect.OpenFile("/files/media/c_u_1_0.pdf/file.pdf")), effects)
        assertEquals(null, viewModel.openingDocumentKey.value)
    }

    @Test
    fun ownDocumentStillOnTheDeviceIsOpenedWithoutDownloading() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()

        viewModel.onAction(ChatAction.OpenDocument(key = "m1", source = MediaSource.Local("/picked/cv.pdf"), fileName = "cv.pdf"))
        runCurrent()

        assertTrue(mediaFiles.downloads.isEmpty())
        assertEquals(listOf<ChatEffect>(ChatEffect.OpenFile("/picked/cv.pdf")), effects)
    }

    @Test
    fun aMessageFileIsDownloadedIntoTheStateItsBubbleReads() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        val source = MediaSource.Remote("c/u/1/0.mp4")
        mediaFiles.downloadResult = AppResult.Success("/files/media/c_u_1_0.mp4")

        viewModel.onAction(ChatAction.DownloadMedia(source = source, file = videoFile(), isAutomatic = false))
        advanceUntilIdle()

        assertEquals(listOf("c/u/1/0.mp4"), mediaFiles.downloads)
        assertEquals(listOf("clip.mp4"), mediaFiles.downloadNames)
        assertEquals(MediaDownloadUi.Downloaded("/files/media/c_u_1_0.mp4"), viewModel.downloads.stateOf(source))
        assertTrue(effects.isEmpty())
    }

    @Test
    fun twoBubblesOfOneFileDownloadItOnce() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        val action = ChatAction.DownloadMedia(
            source = MediaSource.Remote("c/u/1/0.mp4"),
            file = videoFile(),
            isAutomatic = false,
        )

        // The same file forwarded into this chat twice, or one bubble recomposing: one download.
        viewModel.onAction(action)
        viewModel.onAction(action)
        advanceUntilIdle()

        assertEquals(listOf("c/u/1/0.mp4"), mediaFiles.downloads)
    }

    @Test
    fun aRefusedDownloadIsReportedAndOfferedAgain() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        val source = MediaSource.Remote("c/u/1/0.mp4")
        mediaFiles.downloadResult = AppResult.Failure(MediaError.Network)

        viewModel.onAction(ChatAction.DownloadMedia(source = source, file = videoFile(), isAutomatic = false))
        advanceUntilIdle()

        assertEquals(MediaDownloadUi.Failed, viewModel.downloads.stateOf(source))
        assertEquals(listOf<ChatEffect>(ChatEffect.ShowMediaError(MediaError.Network)), effects)
    }

    @Test
    fun aPhotoThatAskedForItselfFailsQuietly() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        val source = MediaSource.Remote("c/u/1/0.jpg")
        mediaFiles.downloadResult = AppResult.Failure(MediaError.Network)

        viewModel.onAction(ChatAction.DownloadMedia(source = source, file = photoFile(), isAutomatic = true))
        advanceUntilIdle()

        // Its bubble offers the download again; nobody is told about a photo they never asked for.
        assertEquals(MediaDownloadUi.Failed, viewModel.downloads.stateOf(source))
        assertTrue(effects.isEmpty())
    }

    @Test
    fun aFileTheDeviceAlreadyHoldsIsNotDownloadedAgain() = runTest(dispatcher) {
        val source = MediaSource.Remote("c/u/1/0.mp4")
        mediaFiles.stored.value = listOf(storedVideo())
        val (viewModel, _) = createViewModel()

        advanceUntilIdle()
        viewModel.onAction(ChatAction.DownloadMedia(source = source, file = videoFile(), isAutomatic = false))
        advanceUntilIdle()

        assertTrue(mediaFiles.downloads.isEmpty())
        assertEquals(MediaDownloadUi.Downloaded("/files/media/c_u_1_0.mp4"), viewModel.downloads.stateOf(source))
    }

    private fun key(message: Message) = "${message.senderId.value}:${message.clientId.value}"

    @Test
    fun longPressOffersWhatTheMessageAllows() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(collectState = false)
        val stateEmissions = mutableListOf<ChatUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { stateEmissions += it }
        }
        val mine = message(2, sender = "me")
        val peers = message(1)
        messages.timeline.emit(timeline(mine, peers))
        advanceUntilIdle()
        val emissionsBeforeActions = stateEmissions.size

        viewModel.onAction(ChatAction.OpenMessageActions(key(mine)))
        runCurrent()
        val ownActions = assertNotNull(viewModel.messageActions.value)
        assertTrue(ownActions.canEdit)
        assertTrue(ownActions.canReply)
        assertEquals("Message 2", ownActions.copyText)
        assertEquals(MessageActionPolicy.QUICK_REACTIONS, ownActions.reactions.toList())
        // Texts have nothing to show in the media viewer.
        assertFalse(ownActions.canOpenInViewer)
        assertEquals(emissionsBeforeActions, stateEmissions.size)

        viewModel.onAction(ChatAction.OpenMessageActions(key(peers)))
        runCurrent()
        assertFalse(assertNotNull(viewModel.messageActions.value).canEdit)
        assertEquals(emissionsBeforeActions, stateEmissions.size)

        viewModel.onAction(ChatAction.DismissMessageActions)
        runCurrent()
        assertNull(viewModel.messageActions.value)
        assertEquals(emissionsBeforeActions, stateEmissions.size)
    }

    @Test
    fun voiceMessagesAndAudioFilesCanBeOpenedInTheViewerFromTheActions() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        val voice = message(2).copy(
            content = MessageContent.Audio(AudioAttachment(MediaSource.Remote("c/u/2/0.m4a"), durationMillis = 3_000)),
        )
        val song = message(1, sender = "me").copy(
            content = MessageContent.AudioFile(AudioFileAttachment(MediaSource.Remote("c/u/1/0.mp3"), fileName = "Song.mp3"), caption = "Listen"),
        )
        messages.timeline.emit(timeline(voice, song))
        advanceUntilIdle()

        viewModel.onAction(ChatAction.OpenMessageActions(key(voice)))
        runCurrent()
        val voiceActions = assertNotNull(viewModel.messageActions.value)
        assertTrue(voiceActions.canOpenInViewer)
        assertNull(voiceActions.copyText)

        viewModel.onAction(ChatAction.OpenMessageActions(key(song)))
        runCurrent()
        val songActions = assertNotNull(viewModel.messageActions.value)
        assertTrue(songActions.canOpenInViewer)
        // The caption is copied and can be edited, like other media.
        assertEquals("Listen", songActions.copyText)
        assertTrue(songActions.canEdit)
    }

    @Test
    fun filesFromTheAudioPickerAreSentAsAudioFiles() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        val song = LocalFile(uri = "/picked/song.mp3", name = "song.mp3", sizeBytes = 3_000, mimeType = "audio/mpeg")

        viewModel.onAction(ChatAction.AttachFiles(listOf(song, pdf), source = AttachSource.Audio))
        viewModel.onAction(ChatAction.SendMessage("Listen"))
        runCurrent()

        // The PDF slipped through the picker: it goes as a document.
        assertEquals(listOf(MessageDraft.AudioFile(song, caption = "Listen"), MessageDraft.Document(pdf)), messages.sent)
    }

    @Test
    fun aReplyQuotesTheMessageOnce() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        val quoted = message(1)
        messages.timeline.emit(timeline(quoted))
        advanceUntilIdle()

        viewModel.onAction(ChatAction.StartReply(key(quoted)))
        advanceUntilIdle()
        val mode = viewModel.composerMode.value as? ComposerModeUi.Replying
        assertEquals(quoted.id.value, mode?.reply?.messageId)

        viewModel.onAction(ChatAction.SendMessage("Sure"))
        viewModel.onAction(ChatAction.SendMessage("And another thing"))
        runCurrent()

        assertEquals(listOf(quoted.toReplyPreview(), null), messages.replies)
        assertEquals(ComposerModeUi.Compose, viewModel.composerMode.value)
    }

    @Test
    fun editingFillsTheFieldAndSavesTheText() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        val mine = message(1, sender = "me")
        messages.timeline.emit(timeline(mine))
        advanceUntilIdle()

        viewModel.onAction(ChatAction.StartEdit(mine.id.value))
        runCurrent()
        assertEquals(listOf<ChatEffect>(ChatEffect.FillComposer("Message 1")), effects)
        assertTrue(viewModel.composerMode.value is ComposerModeUi.Editing)

        viewModel.onAction(ChatAction.SendMessage("Message 1, fixed"))
        runCurrent()

        assertEquals(listOf<Pair<MessageId, String?>>(mine.id to "Message 1, fixed"), messages.edits)
        assertTrue(messages.sent.isEmpty())
        assertEquals(ComposerModeUi.Compose, viewModel.composerMode.value)
    }

    @Test
    fun aFailedEditKeepsTheText() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        val mine = message(1, sender = "me")
        messages.timeline.emit(timeline(mine))
        advanceUntilIdle()
        messages.actionResult = AppResult.Failure(MessageError.ActionNotAllowed)

        viewModel.onAction(ChatAction.StartEdit(mine.id.value))
        viewModel.onAction(ChatAction.SendMessage("Too late"))
        runCurrent()

        assertTrue(viewModel.composerMode.value is ComposerModeUi.Editing)
        assertEquals(
            listOf(
                ChatEffect.FillComposer("Message 1"),
                ChatEffect.FillComposer("Too late"),
                ChatEffect.ShowMessageError(MessageError.ActionNotAllowed),
            ),
            effects,
        )
    }

    @Test
    fun startingAnEditWhileOfflineIsRefusedAndDoesNotEnterEditMode() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        val mine = message(1, sender = "me")
        messages.timeline.emit(timeline(mine))
        connectivity.isOnline.value = false
        advanceUntilIdle()

        assertTrue(viewModel.isOffline.value)
        viewModel.onAction(ChatAction.OpenMessageActions(key(mine)))
        runCurrent()
        // The policy still marks the message as editable so the sheet keeps the row (disabled with reason).
        assertTrue(assertNotNull(viewModel.messageActions.value).canEdit)

        viewModel.onAction(ChatAction.StartEdit(mine.id.value))
        runCurrent()

        assertEquals(ComposerModeUi.Compose, viewModel.composerMode.value)
        assertEquals(listOf<ChatEffect>(ChatEffect.ShowMessageError(MessageError.Network)), effects)
        assertTrue(messages.edits.isEmpty())
    }

    @Test
    fun losingConnectivityWhileEditingKeepsTheEditUntilBackOnline() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        val mine = message(1, sender = "me")
        messages.timeline.emit(timeline(mine))
        advanceUntilIdle()

        viewModel.onAction(ChatAction.StartEdit(mine.id.value))
        runCurrent()
        assertTrue(viewModel.composerMode.value is ComposerModeUi.Editing)

        connectivity.isOnline.value = false
        advanceUntilIdle()
        assertTrue(viewModel.isOffline.value)

        // Even if a save is attempted while offline, the edit and its text stay in place.
        viewModel.onAction(ChatAction.SendMessage("Message 1, offline edit"))
        runCurrent()
        assertTrue(viewModel.composerMode.value is ComposerModeUi.Editing)
        assertTrue(messages.edits.isEmpty())
        assertEquals(
            listOf(
                ChatEffect.FillComposer("Message 1"),
                ChatEffect.FillComposer("Message 1, offline edit"),
                ChatEffect.ShowMessageError(MessageError.Network),
            ),
            effects,
        )

        connectivity.isOnline.value = true
        advanceUntilIdle()
        assertFalse(viewModel.isOffline.value)

        viewModel.onAction(ChatAction.SendMessage("Message 1, offline edit"))
        runCurrent()
        assertEquals(listOf<Pair<MessageId, String?>>(mine.id to "Message 1, offline edit"), messages.edits)
        assertEquals(ComposerModeUi.Compose, viewModel.composerMode.value)
    }

    @Test
    fun messageDeletionDialogChangesDoNotEmitAggregateChatState() = runTest(dispatcher) {
        val mine = message(2, sender = "me")
        messages.timeline.emit(timeline(mine))
        val (viewModel, _) = createViewModel(collectState = false)
        val stateEmissions = mutableListOf<ChatUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { stateEmissions += it }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.messageDeletion.collect {} }
        advanceUntilIdle()
        val emissionsBeforeDialog = stateEmissions.size

        viewModel.onAction(ChatAction.RequestMessageDeletion(key(mine)))
        advanceUntilIdle()
        assertEquals(MessageDeletionUi(mine.id.value, canDeleteForEveryone = true), viewModel.messageDeletion.value)
        assertEquals(emissionsBeforeDialog, stateEmissions.size)

        viewModel.onAction(ChatAction.DismissMessageDeletion)
        advanceUntilIdle()
        assertNull(viewModel.messageDeletion.value)
        assertEquals(emissionsBeforeDialog, stateEmissions.size)
    }

    @Test
    fun deletingForEveryoneWhileOfflineIsRefusedAndKeepsTheDialogOpen() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        val mine = message(2, sender = "me")
        messages.timeline.emit(timeline(mine))
        connectivity.isOnline.value = false
        advanceUntilIdle()

        viewModel.onAction(ChatAction.RequestMessageDeletion(key(mine)))
        runCurrent()
        assertEquals(MessageDeletionUi(mine.id.value, canDeleteForEveryone = true), viewModel.messageDeletion.value)
        assertTrue(viewModel.isOffline.value)

        viewModel.onAction(ChatAction.ConfirmMessageDeletion(forEveryone = true))
        runCurrent()
        assertTrue(messages.deletedForEveryone.isEmpty())
        assertTrue(messages.deletedForMe.isEmpty())
        assertEquals(MessageDeletionUi(mine.id.value, canDeleteForEveryone = true), viewModel.messageDeletion.value)
        assertEquals(listOf<ChatEffect>(ChatEffect.ShowMessageError(MessageError.Network)), effects)

        connectivity.isOnline.value = true
        advanceUntilIdle()
        assertFalse(viewModel.isOffline.value)

        viewModel.onAction(ChatAction.ConfirmMessageDeletion(forEveryone = true))
        runCurrent()
        assertEquals(listOf(mine.id), messages.deletedForEveryone)
        assertNull(viewModel.messageDeletion.value)
    }

    @Test
    fun whenAMessageTurnsIntoATombstoneItsOpenSheetAndDeletionDialogDropEditAndDeleteForEveryone() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        val mine = message(2, sender = "me")
        messages.timeline.emit(timeline(mine))
        advanceUntilIdle()

        viewModel.onAction(ChatAction.OpenMessageActions(key(mine)))
        runCurrent()
        assertTrue(assertNotNull(viewModel.messageActions.value).canEdit)

        // Synced from another device as deleted while the sheet is open.
        val deleted = mine.copy(content = MessageContent.Deleted)
        messages.timeline.emit(timeline(deleted))
        advanceUntilIdle()
        val updatedActions = assertNotNull(viewModel.messageActions.value)
        assertFalse(updatedActions.canEdit)
        assertFalse(updatedActions.canForward)
        assertNull(updatedActions.copyText)
        assertTrue(updatedActions.reactions.isEmpty())

        // Reopen with active, open deletion dialog, then sync tombstone while dialog is open.
        viewModel.onAction(ChatAction.DismissMessageActions)
        messages.timeline.emit(timeline(mine))
        advanceUntilIdle()
        viewModel.onAction(ChatAction.RequestMessageDeletion(key(mine)))
        runCurrent()
        assertEquals(MessageDeletionUi(mine.id.value, canDeleteForEveryone = true), viewModel.messageDeletion.value)

        messages.timeline.emit(timeline(deleted))
        advanceUntilIdle()
        assertEquals(MessageDeletionUi(mine.id.value, canDeleteForEveryone = false), viewModel.messageDeletion.value)
    }

    @Test
    fun reconnectingAfterTimeWindowExpiresDropsEditAndDeleteForEveryoneFromOpenOverlays() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        val mine = message(2, sender = "me")
        connectivity.isOnline.value = false
        messages.timeline.emit(timeline(mine))
        advanceUntilIdle()

        viewModel.onAction(ChatAction.OpenMessageActions(key(mine)))
        runCurrent()
        assertTrue(assertNotNull(viewModel.messageActions.value).canEdit)

        // The 15-minute edit window expires before the connection returns.
        now = mine.sentAt + MessageActionPolicy.EDIT_WINDOW + 1.seconds
        connectivity.isOnline.value = true
        advanceUntilIdle()
        assertFalse(assertNotNull(viewModel.messageActions.value).canEdit)

        // Still within the 48-hour delete-for-everyone window when opened offline.
        viewModel.onAction(ChatAction.DismissMessageActions)
        connectivity.isOnline.value = false
        advanceUntilIdle()
        viewModel.onAction(ChatAction.RequestMessageDeletion(key(mine)))
        runCurrent()
        assertEquals(MessageDeletionUi(mine.id.value, canDeleteForEveryone = true), viewModel.messageDeletion.value)

        // The 48-hour delete-for-everyone window expires before the connection returns.
        now = mine.sentAt + MessageActionPolicy.DELETE_FOR_EVERYONE_WINDOW + 1.seconds
        connectivity.isOnline.value = true
        advanceUntilIdle()
        assertEquals(MessageDeletionUi(mine.id.value, canDeleteForEveryone = false), viewModel.messageDeletion.value)
    }

    @Test
    fun tappingTheOwnReactionAgainRemovesIt() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        val reacted = message(1).copy(reactions = listOf(MessageReaction(UserId("me"), "👍")))
        messages.timeline.emit(timeline(reacted))
        advanceUntilIdle()

        viewModel.onAction(ChatAction.ToggleReaction(reacted.id.value, "👍"))
        viewModel.onAction(ChatAction.ToggleReaction(reacted.id.value, "❤️"))
        runCurrent()

        assertEquals(listOf(reacted.id to null, reacted.id to "❤️"), messages.reactions)
    }

    @Test
    fun customReactionsUpdateRecentHistoryAndSurfaceActiveEmojiInQuickStrip() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        val target = message(1)
        messages.timeline.emit(timeline(target))
        advanceUntilIdle()

        // Reacting with a custom emoji closes the sheet, sends the emoji, and records recent history.
        viewModel.onAction(ChatAction.ToggleReaction(target.id.value, "🔥"))
        viewModel.onAction(ChatAction.ToggleReaction(target.id.value, "🎉"))
        advanceUntilIdle()
        assertEquals<List<Pair<MessageId, String?>>>(listOf(target.id to "🔥", target.id to "🎉"), messages.reactions)

        // When the message carries the viewer's custom emoji, opening actions surfaces it on the strip.
        val withCustom = target.copy(reactions = listOf(MessageReaction(UserId("me"), "🎉")))
        messages.timeline.emit(timeline(withCustom))
        advanceUntilIdle()

        viewModel.onAction(ChatAction.OpenMessageActions(key(withCustom)))
        runCurrent()
        val openActions = assertNotNull(viewModel.messageActions.value)
        assertEquals("🎉", openActions.selectedReaction)
        assertEquals(listOf("👍", "❤️", "😂", "😮", "😢", "🎉"), openActions.reactions.toList())
        assertEquals(listOf("🎉", "🔥"), openActions.recentReactions.toList())

        // Removing the custom reaction in real time restores the standard six quick reactions.
        messages.timeline.emit(timeline(target))
        advanceUntilIdle()
        val reconciled = assertNotNull(viewModel.messageActions.value)
        assertNull(reconciled.selectedReaction)
        assertEquals(MessageActionPolicy.QUICK_REACTIONS, reconciled.reactions.toList())
    }

    @Test
    fun rapidReactionTogglesSerializePerMessageWithoutNetworkReordering() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        val target = message(1)
        messages.timeline.emit(timeline(target))
        advanceUntilIdle()

        val firstCallGate = CompletableDeferred<Unit>()
        messages.reactionGate = firstCallGate

        // First tap stalls in flight; second tap queues cleanly behind the message's FIFO mutex.
        viewModel.onAction(ChatAction.ToggleReaction(target.id.value, "🔥"))
        viewModel.onAction(ChatAction.ToggleReaction(target.id.value, "🎉"))
        runCurrent()
        assertEquals<List<Pair<MessageId, String?>>>(emptyList(), messages.reactions)

        firstCallGate.complete(Unit)
        advanceUntilIdle()
        assertEquals<List<Pair<MessageId, String?>>>(listOf(target.id to "🔥", target.id to "🎉"), messages.reactions)
    }

    @Test
    fun deletingAsksForMeOrForEveryone() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        val mine = message(2, sender = "me")
        val peers = message(1)
        messages.timeline.emit(timeline(mine, peers))
        advanceUntilIdle()

        viewModel.onAction(ChatAction.OpenMessageActions(key(mine)))
        viewModel.onAction(ChatAction.RequestMessageDeletion(key(mine)))
        runCurrent()
        assertEquals(MessageDeletionUi(mine.id.value, canDeleteForEveryone = true), viewModel.messageDeletion.value)
        viewModel.onAction(ChatAction.ConfirmMessageDeletion(forEveryone = true))
        runCurrent()

        viewModel.onAction(ChatAction.RequestMessageDeletion(key(peers)))
        runCurrent()
        assertEquals(MessageDeletionUi(peers.id.value, canDeleteForEveryone = false), viewModel.messageDeletion.value)
        viewModel.onAction(ChatAction.ConfirmMessageDeletion(forEveryone = false))
        runCurrent()

        assertEquals(listOf(mine.id), messages.deletedForEveryone)
        assertEquals(listOf(listOf(peers.id)), messages.deletedForMe)
        assertNull(viewModel.messageDeletion.value)
    }

    @Test
    fun successfulDeleteForMePublishesOneCommittedAnimationUntilTheListAcknowledgesIt() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(collectState = false)
        val stateEmissions = mutableListOf<ChatUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { stateEmissions += it }
        }
        val peers = message(1)
        messages.timeline.emit(timeline(peers))
        advanceUntilIdle()

        viewModel.onAction(ChatAction.RequestMessageDeletion(key(peers)))
        runCurrent()
        viewModel.onAction(ChatAction.ConfirmMessageDeletion(forEveryone = false))
        advanceUntilIdle()

        assertEquals(listOf(listOf(peers.id)), messages.deletedForMe)
        val request = viewModel.messageDeletionAnimations.value.single()
        assertEquals(key(peers), request.key)
        assertTrue(request.isCommitted)
        val emissionsBeforeAnimationConsumed = stateEmissions.size

        viewModel.onAction(ChatAction.MessageDeletionAnimationConsumed(request.id))
        runCurrent()
        assertTrue(viewModel.messageDeletionAnimations.value.isEmpty())
        assertEquals(emissionsBeforeAnimationConsumed, stateEmissions.size)
    }

    @Test
    fun failedDeleteForMeDoesNotPublishADeletionAnimation() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        val peers = message(1)
        messages.timeline.emit(timeline(peers))
        messages.actionResult = AppResult.Failure(MessageError.Network)
        advanceUntilIdle()

        viewModel.onAction(ChatAction.RequestMessageDeletion(key(peers)))
        runCurrent()
        viewModel.onAction(ChatAction.ConfirmMessageDeletion(forEveryone = false))
        advanceUntilIdle()

        assertTrue(viewModel.messageDeletionAnimations.value.isEmpty())
        assertEquals(listOf<ChatEffect>(ChatEffect.ShowMessageError(MessageError.Network)), effects)
    }

    @Test
    fun deletingSelectedMessagesRemovesStoredMessagesForMeAndDiscardsFailedOutgoingMessages() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        val stored = message(1)
        val failedClientId = ClientMessageId("failed-client")
        messages.timeline.emit(
            AppResult.Success(
                MessageTimeline(
                    viewerId = UserId("me"),
                    messages = listOf(stored),
                    outgoing = listOf(
                        OutgoingMessage(
                            clientId = failedClientId,
                            conversationId = conversationId,
                            content = MessageContent.Text("Not sent"),
                            createdAt = now,
                            status = OutgoingMessageStatus.Failed(MessageError.Network),
                        ),
                    ),
                    isLoaded = true,
                ),
            ),
        )
        advanceUntilIdle()

        viewModel.onAction(ChatAction.DeleteSelectedMessages(listOf(key(stored), "me:${failedClientId.value}")))
        advanceUntilIdle()

        assertEquals(listOf(listOf(stored.id)), messages.deletedForMe)
        assertEquals(listOf(failedClientId), messages.discarded)
        val deletionAnimations = viewModel.messageDeletionAnimations.value
        assertEquals(setOf(key(stored), "me:${failedClientId.value}"), deletionAnimations.map { it.key }.toSet())
        assertTrue(deletionAnimations.all { it.isCommitted })
    }

    @Test
    fun discardingADisputedOutboxBubbleDoesNotDeleteItsCollidingStoredRow() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        val stored = message(1, sender = "me")
        val failed = OutgoingMessage(
            clientId = stored.clientId,
            conversationId = conversationId,
            content = MessageContent.Text("Unconfirmed secure attempt"),
            createdAt = now,
            status = OutgoingMessageStatus.Failed(MessageError.ConfirmationUnknown),
        )
        messages.timeline.emit(AppResult.Success(MessageTimeline(
            viewerId = UserId("me"),
            messages = listOf(stored),
            outgoing = listOf(failed),
            isLoaded = true,
        )))
        advanceUntilIdle()
        val outboxKey = "outbox:me:${stored.clientId.value}"

        viewModel.onAction(ChatAction.OpenMessageActions(outboxKey))
        runCurrent()
        val actions = assertNotNull(viewModel.messageActions.value)
        assertNull(actions.messageId)
        assertTrue(actions.canDelete)
        viewModel.onAction(ChatAction.RequestMessageDeletion(outboxKey))
        runCurrent()

        assertEquals(listOf(stored.clientId), messages.discarded)
        assertTrue(messages.deletedForMe.isEmpty())
        assertTrue(messages.deletedForEveryone.isEmpty())
        assertEquals(listOf(outboxKey), viewModel.messageDeletionAnimations.value.map { it.key })
        assertTrue(viewModel.messageDeletionAnimations.value.single().isCommitted)
    }

    @Test
    fun starringSelectedMessagesAppliesTheStateToEachStoredMessage() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        val first = message(2)
        val second = message(1, sender = "me")
        messages.timeline.emit(timeline(first, second))
        advanceUntilIdle()

        viewModel.onAction(ChatAction.ToggleSelectedStars(listOf(key(first), key(second)), starred = true))
        advanceUntilIdle()

        assertEquals(listOf(first.id to true, second.id to true), messages.starChanges)
    }

    @Test
    fun deletingTheChatClosesTheScreen() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(ChatAction.RequestChatDeletion)
        runCurrent()
        assertTrue(viewModel.chatDeletionDialog.value.isVisible)

        viewModel.onAction(ChatAction.ConfirmChatDeletion)
        runCurrent()

        assertEquals(listOf(conversationId), conversations.deleted)
        assertEquals(listOf<ChatEffect>(ChatEffect.ChatDeleted), effects)
        assertFalse(viewModel.chatDeletionDialog.value.isVisible)
    }

    @Test
    fun mutingAConversationStoresTheEndOfTheMuteAndConfirms() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        conversations.conversation.value = AppResult.Success(preview())
        advanceUntilIdle()

        viewModel.onAction(ChatAction.MuteConversation(MuteDuration.EightHours))
        advanceUntilIdle()

        // The server stores when the mute ends; the screen confirms it right away.
        assertEquals(
            listOf<Pair<ConversationId, Instant?>>(conversationId to Instant.parse("2026-10-08T20:00:00Z")),
            notifications.mutes,
        )
        assertEquals(listOf<ChatEffect>(ChatEffect.ConversationMuteChanged(isMuted = true)), effects)
    }

    @Test
    fun mutingAConversationUntilFurtherNoticeStoresTheFarFutureInstant() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        conversations.conversation.value = AppResult.Success(preview())
        advanceUntilIdle()

        viewModel.onAction(ChatAction.MuteConversation(MuteDuration.Always))
        advanceUntilIdle()

        // "Until I turn them back on" is a mute, never the `null` that would switch them on.
        assertEquals(listOf<Pair<ConversationId, Instant?>>(conversationId to MuteDuration.Forever), notifications.mutes)
        assertEquals(listOf<ChatEffect>(ChatEffect.ConversationMuteChanged(isMuted = true)), effects)
    }

    @Test
    fun unmutingAConversationClearsTheMuteAndConfirms() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        conversations.conversation.value = AppResult.Success(preview(mutedUntil = Instant.parse("2026-10-09T12:00:00Z")))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.isMuted.collect {} }
        advanceUntilIdle()
        assertTrue(viewModel.isMuted.value)

        viewModel.onAction(ChatAction.UnmuteConversation)
        advanceUntilIdle()

        assertEquals(listOf<Pair<ConversationId, Instant?>>(conversationId to null), notifications.mutes)
        assertEquals(listOf<ChatEffect>(ChatEffect.ConversationMuteChanged(isMuted = false)), effects)
    }

    @Test
    fun aRefusedMuteIsReported() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        conversations.conversation.value = AppResult.Success(preview())
        notifications.result = AppResult.Failure(ConversationError.Network)
        advanceUntilIdle()

        viewModel.onAction(ChatAction.MuteConversation(MuteDuration.OneHour))
        advanceUntilIdle()

        assertEquals(
            listOf<ChatEffect>(ChatEffect.ShowConversationError(ConversationError.Network)),
            effects,
        )
    }

    private fun TestScope.createSearchViewModel(encrypted: Boolean = false): ChatSearchViewModel {
        if (messages.timeline.replayCache.isEmpty()) messages.timeline.tryEmit(timeline())
        val vm = ChatSearchViewModel(
            conversationId = conversationId,
            observeMessages = ObserveMessagesUseCase(messages),
            observeConversation = ObserveConversationUseCase(conversations),
            searchMessages = SearchMessagesUseCase(messages),
            decryptMessage = DecryptMessageUseCase(cryptoPlatform, messages, dispatcher),
            security = ConversationSecurityUseCase(FakeChatDeviceKeys(encrypted), DeviceTrustUseCase(cryptoPlatform)),
            openingCache = ChatOpeningCache(currentUserId = { null }),
            clock = object : Clock { override fun now(): Instant = now },
            mappingDispatcher = dispatcher,
            timeZone = { TimeZone.UTC },
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        return vm
    }

    @Test
    fun openingSearchEmitsNavigationWithoutChangingTheChatTimeline() = runTest(dispatcher) {
        val (vm, effects) = createViewModel()
        advanceUntilIdle()
        val before = vm.state.value.items
        vm.onAction(ChatAction.OpenSearch)
        advanceUntilIdle()
        assertEquals(listOf(ChatEffect.OpenSearch), effects)
        assertEquals(before, vm.state.value.items)
        assertTrue(messages.searches.isEmpty())
    }

    @Test
    fun searchingTheChatAsksTheServerAndListsTheMatches() = runTest(dispatcher) {
        val viewModel = createSearchViewModel()
        conversations.conversation.value = AppResult.Success(preview())
        val match = message(1)
        val cursor = MessageCursor(sentAt = match.sentAt, messageId = match.id)
        messages.searchPages = mutableListOf(
            AppResult.Success(SearchPage(items = listOf(match), nextCursor = cursor, hasMore = true)),
        )
        advanceUntilIdle()

        viewModel.onAction(ChatSearchAction.QueryChanged("  Message 1  "))
        advanceUntilIdle()

        val search = viewModel.state.value
        assertEquals("Message 1", search.query)
        // The term travels to the server, not through the pages the device happens to store.
        assertEquals(listOf<Pair<String, MessageCursor?>>("Message 1" to null), messages.searches)
        assertEquals(listOf(match.id.value), search.results.map { it.messageId })
        assertEquals(DateLabel.Today, search.results.single().day)
        assertNull(search.results.single().senderName, "A direct chat needs no sender")
        assertTrue(search.isLoaded)
        assertTrue(search.hasMore)

        // The page after the matches continues where the last one ended (R-PAGE-1).
        val older = message(2)
        messages.searchPages = mutableListOf(
            AppResult.Success(SearchPage(items = listOf(older), hasMore = false)),
        )
        viewModel.onAction(ChatSearchAction.LoadMore)
        advanceUntilIdle()

        assertEquals(
            listOf("Message 1" to null, "Message 1" to cursor),
            messages.searches,
        )
        assertEquals(listOf(match.id.value, older.id.value), viewModel.state.value.results.map { it.messageId })
        assertFalse(viewModel.state.value.hasMore)
    }

    @Test
    fun anEmptySearchBoxDropsTheMatchesWithoutAskingAgain() = runTest(dispatcher) {
        val viewModel = createSearchViewModel()
        conversations.conversation.value = AppResult.Success(preview())
        messages.searchPages = mutableListOf(AppResult.Success(SearchPage(items = listOf(message(1)))))
        advanceUntilIdle()
        viewModel.onAction(ChatSearchAction.QueryChanged("Message"))
        advanceUntilIdle()
        assertTrue(viewModel.state.value.results.isNotEmpty())

        viewModel.onAction(ChatSearchAction.QueryChanged("   "))
        advanceUntilIdle()

        val search = viewModel.state.value
        assertEquals("", search.query)
        assertTrue(search.results.isEmpty())
        assertFalse(search.isLoaded)
        assertEquals(1, messages.searches.size, "An empty box is not a query")
    }

    @Test
    fun aFailedSearchWaitsForTheRetryInsteadOfAskingAgain() = runTest(dispatcher) {
        val viewModel = createSearchViewModel()
        conversations.conversation.value = AppResult.Success(preview())
        messages.searchPages = mutableListOf(AppResult.Failure(MessageError.Network))
        advanceUntilIdle()

        viewModel.onAction(ChatSearchAction.QueryChanged("Message"))
        advanceUntilIdle()

        val search = viewModel.state.value
        assertEquals(MessageError.Network, search.failure)
        assertEquals(LoadMoreStatus.Failed, search.loadMoreStatus)

        // Nothing asks again on its own, so a search never spins while the server is unreachable (R-PAGE-6).
        viewModel.onAction(ChatSearchAction.LoadMore)
        advanceUntilIdle()
        assertEquals(1, messages.searches.size)

        messages.searchPages = mutableListOf(AppResult.Success(SearchPage(items = listOf(message(1)))))
        viewModel.onAction(ChatSearchAction.Retry)
        advanceUntilIdle()
        assertEquals(2, messages.searches.size)
        assertEquals(listOf(message(1).id.value), viewModel.state.value.results.map { it.messageId })
    }

    @Test
    fun encryptedChatSearchStaysOnTheDeviceAndFindsTheOpenedTimeline() = runTest(dispatcher) {
        val viewModel = createSearchViewModel(encrypted = true)
        conversations.conversation.value = AppResult.Success(preview())
        messages.timeline.emit(timeline(message(2), message(1), hasOlder = true))
        advanceUntilIdle()

        viewModel.onAction(ChatSearchAction.QueryChanged("Message 1"))
        advanceUntilIdle()

        val search = viewModel.state.value
        assertTrue(search.isLocal)
        assertTrue(search.localHistoryLimited)
        assertTrue(search.isLoaded)
        assertEquals(listOf(message(1).id.value), search.results.map { it.messageId })
        assertTrue(messages.searches.isEmpty(), "An encrypted chat never sends the query to search_messages")
    }

    @Test
    fun encryptedChatSearchWorksOfflineAndClearsWithoutARemoteRequest() = runTest(dispatcher) {
        val viewModel = createSearchViewModel(encrypted = true)
        conversations.conversation.value = AppResult.Success(preview())
        messages.timeline.emit(timeline(message(1)))
        connectivity.isOnline.value = false
        advanceUntilIdle()

        viewModel.onAction(ChatSearchAction.QueryChanged("Message"))
        advanceUntilIdle()
        assertEquals(1, viewModel.state.value.results.size)
        assertNull(viewModel.state.value.failure)

        viewModel.onAction(ChatSearchAction.QueryChanged(" "))
        advanceUntilIdle()
        assertTrue(viewModel.state.value.results.isEmpty())
        assertTrue(messages.searches.isEmpty())
    }

    @Test
    fun localSearchUpdatesWhenLoadedMessagesAreEditedOrDeleted() = runTest(dispatcher) {
        val vm = createSearchViewModel(encrypted = true)
        messages.timeline.emit(timeline(message(1)))
        advanceUntilIdle()
        vm.onAction(ChatSearchAction.QueryChanged("Message"))
        advanceUntilIdle()
        assertEquals(1, vm.state.value.results.size)

        messages.timeline.emit(timeline(message(1).copy(content = MessageContent.Deleted)))
        advanceUntilIdle()
        assertTrue(vm.state.value.results.isEmpty())
        assertTrue(messages.searches.isEmpty())
    }

    @Test
    fun aColdEncryptedTimelineFailureIsRetryableAndNeverSentToTheServer() = runTest(dispatcher) {
        messages.timeline.emit(AppResult.Failure(MessageError.Network))
        val vm = createSearchViewModel(encrypted = true)
        vm.onAction(ChatSearchAction.QueryChanged("Message"))
        advanceUntilIdle()
        assertEquals(MessageError.Network, vm.state.value.failure)
        assertFalse(vm.state.value.isSearching)
        assertTrue(messages.searches.isEmpty())

        messages.timeline.emit(timeline(message(1)))
        advanceUntilIdle()
        vm.onAction(ChatSearchAction.Retry)
        advanceUntilIdle()
        assertNull(vm.state.value.failure)
        assertEquals(1, vm.state.value.results.size)
    }

    @Test
    fun pickingAMatchClosesTheSearchAndAsksTheTimelineToJumpToIt() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(collectState = false)
        val stateEmissions = mutableListOf<ChatUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { stateEmissions += it }
        }
        conversations.conversation.value = AppResult.Success(preview())
        advanceUntilIdle()
        val emissionsBeforeJump = stateEmissions.size

        viewModel.onAction(ChatAction.OpenSearchResult(message(1).id.value))
        advanceUntilIdle()
        assertEquals(message(1).id.value, viewModel.pendingJumpMessageId.value)
        assertEquals(emissionsBeforeJump, stateEmissions.size)

        viewModel.onAction(ChatAction.SearchJumpHandled)
        advanceUntilIdle()
        assertNull(viewModel.pendingJumpMessageId.value)
        assertEquals(emissionsBeforeJump, stateEmissions.size)
    }

    @Test
    fun peerPresenceIsIndependentFromAggregateChatUiState() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(collectState = false)
        val stateEmissions = mutableListOf<ChatUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { stateEmissions += it }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.peerPresenceStatus.collect {}
        }
        conversations.conversation.value = AppResult.Success(preview())
        advanceUntilIdle()

        // Hidden by default when offline without a permitted last-seen timestamp.
        assertNull(viewModel.peerPresenceStatus.value)

        // Online peer exposes Online status immediately.
        presence.online.value = setOf(jane.id)
        advanceUntilIdle()
        assertEquals(PresenceStatusLabel.Online, viewModel.peerPresenceStatus.value)

        // Disconnect transitions peer to offline and shows their last-seen minute bucket.
        presence.online.value = emptySet()
        presence.lastSeen.value = mapOf(jane.id to now - 300.seconds)
        runCurrent()
        assertEquals(PresenceStatusLabel.MinutesAgo(5), viewModel.peerPresenceStatus.value)
        val stateEmissionsBeforeMinuteTick = stateEmissions.size

        // A minute-label update refreshes only the top bar, not the aggregate chat screen state.
        now += 60.seconds
        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals(PresenceStatusLabel.MinutesAgo(6), viewModel.peerPresenceStatus.value)
        assertEquals(stateEmissionsBeforeMinuteTick, stateEmissions.size)

        // Privacy restricted ('nobody' / non-friend 'friends' / block) clears lastSeenAt cleanly.
        presence.lastSeen.value = emptyMap()
        advanceUntilIdle()
        assertNull(viewModel.peerPresenceStatus.value)
    }

    @Test
    fun groupOnlineMemberCountUpdatesWithoutEmittingAggregateChatUiState() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(collectState = false)
        val stateEmissions = mutableListOf<ChatUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { stateEmissions += it }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.peerOnlineMemberCount.collect {}
        }
        val me = UserProfile(id = UserId("me"), username = "me")
        val bob = UserProfile(id = UserId("bob"), username = "bob")
        conversations.conversation.value = AppResult.Success(groupPreview(me, jane, bob))
        messages.timeline.emit(timeline(message(1)))
        presence.online.value = setOf(me.id, jane.id)
        advanceUntilIdle()
        assertEquals(1, viewModel.peerOnlineMemberCount.value)
        val emissionsBeforeAnotherMemberComesOnline = stateEmissions.size

        presence.online.value = setOf(me.id, jane.id, bob.id)
        advanceUntilIdle()

        assertEquals(2, viewModel.peerOnlineMemberCount.value)
        assertEquals(emissionsBeforeAnotherMemberComesOnline, stateEmissions.size)
    }

    @Test
    fun changedPeerKeyNeedsTheOtherPersonsNumberBeforeTheChatCanRepin() = runTest(dispatcher) {
        cryptoPlatform.ensureIdentity()
        val original = CryptoPlatform().ensureIdentity()
        val replacement = CryptoPlatform().ensureIdentity()
        val keys = FakeChatDeviceKeys(pinnedKey = original.publicKey, pendingKey = replacement.publicKey)
        val (viewModel, _) = createViewModel(encrypted = true, deviceKeys = keys)
        conversations.conversation.value = AppResult.Success(preview())
        advanceUntilIdle()
        val changed = assertNotNull(viewModel.securityState.value.security?.changedSafetyNumber)
        assertTrue(viewModel.securityState.value.security?.isKeyChangeDialogVisible == true)
        assertFalse(viewModel.securityState.value.security?.isVerified == true)

        viewModel.onAction(ChatAction.OpenSecurityDialog)
        advanceUntilIdle()
        assertFalse(viewModel.securityState.value.security?.isDialogVisible == true)
        viewModel.onAction(ChatAction.RecordManualComparison(changed))
        advanceUntilIdle()
        assertEquals(original.publicKey, keys.pinnedKey)
        assertFalse(viewModel.securityState.value.security?.isVerified == true)

        viewModel.onAction(ChatAction.AcceptPeerKeyChange("not-the-number", changed))
        advanceUntilIdle()
        assertEquals(original.publicKey, keys.pinnedKey)
        assertTrue(viewModel.securityState.value.security?.isKeyChangeMismatch == true)

        // A directory update before the user confirms cannot accept the *new* candidate on the
        // strength of the old dialog's number, even when the entered number matched that dialog.
        val unexpected = CryptoPlatform().ensureIdentity()
        keys.pendingKey = unexpected.publicKey
        viewModel.onAction(ChatAction.AcceptPeerKeyChange(changed, changed))
        advanceUntilIdle()
        assertEquals(original.publicKey, keys.pinnedKey)
        val current = assertNotNull(viewModel.securityState.value.security?.changedSafetyNumber)
        assertNotEquals(changed, current)

        viewModel.onAction(ChatAction.AcceptPeerKeyChange(current, current))
        advanceUntilIdle()
        assertEquals(unexpected.publicKey, keys.pinnedKey)
        assertNull(viewModel.securityState.value.security?.changedSafetyNumber)
        assertTrue(viewModel.securityState.value.security?.isVerified == true)
    }

    @Test
    fun scanningThePeersQrInOptionalDetailsVerifiesOnlyTheFullMatchingNumber() = runTest(dispatcher) {
        cryptoPlatform.ensureIdentity()
        val key = CryptoPlatform().ensureIdentity().publicKey
        val scanner = ManualQrCodeScanner()
        val (viewModel, _) = createViewModel(
            encrypted = true,
            deviceKeys = FakeChatDeviceKeys(pinnedKey = key),
            qrCodeScanner = scanner,
        )
        conversations.conversation.value = AppResult.Success(preview())
        messages.timeline.emit(timeline())
        advanceUntilIdle()
        val number = assertNotNull(viewModel.securityState.value.security?.safetyNumber)
        val action = ChatAction.ScanSafetyNumber(0L, "Scan", "Peer screen", "Cancel")

        viewModel.onAction(ChatAction.OpenSecurityDialog)
        viewModel.onAction(action)
        scanner.deliver(number.take(16))
        advanceUntilIdle()
        assertTrue(viewModel.securityState.value.security?.isRejected == true)
        assertFalse(viewModel.securityState.value.security?.isVerified == true)

        viewModel.onAction(action)
        scanner.deliver(number)
        advanceUntilIdle()
        assertTrue(viewModel.securityState.value.security?.isVerified == true)
    }

    @Test
    fun scanningAChangedKeyUsesTheSameComparisonAndTheDisplayedCandidate() = runTest(dispatcher) {
        cryptoPlatform.ensureIdentity()
        val original = CryptoPlatform().ensureIdentity()
        val replacement = CryptoPlatform().ensureIdentity()
        val keys = FakeChatDeviceKeys(pinnedKey = original.publicKey, pendingKey = replacement.publicKey)
        val scanner = ManualQrCodeScanner()
        val (viewModel, _) = createViewModel(encrypted = true, deviceKeys = keys, qrCodeScanner = scanner)
        conversations.conversation.value = AppResult.Success(preview())
        advanceUntilIdle()
        val shown = assertNotNull(viewModel.securityState.value.security?.changedSafetyNumber)

        val action = ChatAction.ScanSafetyNumber(0L, "Scan", "Peer screen", "Cancel", changedKeyNumber = shown)
        viewModel.onAction(action)
        scanner.deliver("https://example.invalid/$shown")
        advanceUntilIdle()
        assertEquals(original.publicKey, keys.pinnedKey)
        assertTrue(viewModel.securityState.value.security?.isKeyChangeMismatch == true)

        viewModel.onAction(action)
        val another = CryptoPlatform().ensureIdentity()
        keys.pendingKey = another.publicKey
        scanner.deliver(shown)
        advanceUntilIdle()
        assertEquals(original.publicKey, keys.pinnedKey)

        val current = assertNotNull(viewModel.securityState.value.security?.changedSafetyNumber)
        viewModel.onAction(action.copy(changedKeyNumber = current))
        scanner.deliver(current)
        advanceUntilIdle()
        assertEquals(another.publicKey, keys.pinnedKey)
        assertTrue(viewModel.securityState.value.security?.isVerified == true)
    }

    @Test
    fun aLateFirstPinRefreshesOptionalSecurityDetailsWithoutAConversationChange() = runTest(dispatcher) {
        cryptoPlatform.ensureIdentity()
        val keys = FakeChatDeviceKeys()
        val (viewModel, _) = createViewModel(encrypted = true, deviceKeys = keys)
        conversations.conversation.value = AppResult.Success(preview())
        messages.timeline.emit(timeline())
        runCurrent()
        assertNull(viewModel.securityState.value.security)
        assertTrue(viewModel.securityState.value.isEncrypted)

        keys.pinnedKey = CryptoPlatform().ensureIdentity().publicKey
        keys.notifyKeyChanged()
        runCurrent()

        assertNotNull(viewModel.securityState.value.security)
        assertFalse(viewModel.securityState.value.security?.isVerified == true)
        assertTrue(viewModel.securityState.value.security?.isPeerIdentified == true)
    }

    @Test
    fun anEncryptedChatWaitsForItsContactBeforeShowingAnIdentityMismatch() = runTest(dispatcher) {
        cryptoPlatform.ensureIdentity()
        val keys = FakeChatDeviceKeys(pinnedKey = CryptoPlatform().ensureIdentity().publicKey)
        val (viewModel, _) = createViewModel(encrypted = true, deviceKeys = keys)
        messages.timeline.emit(timeline())
        advanceUntilIdle()

        assertTrue(viewModel.securityState.value.isEncrypted)
        assertNull(viewModel.securityState.value.security)

        conversations.conversation.value = AppResult.Success(preview())
        advanceUntilIdle()
        assertNull(viewModel.securityState.value.security?.attention())

        // Once a contact is known, a real pin/account conflict must still be called out.
        conversations.conversation.value = AppResult.Success(
            preview().copy(peer = jane.copy(id = UserId("someone-else"), username = "someone-else")),
        )
        advanceUntilIdle()
        assertEquals(ChatSecurityAttention.PeerMismatch, viewModel.securityState.value.security?.attention())
    }

    @Test
    fun firstEncryptedSendDoesNotRequireQrButOptionalComparisonStillWorks() = runTest(dispatcher) {
        cryptoPlatform.ensureIdentity()
        val peerKey = CryptoPlatform().ensureIdentity().publicKey
        val keys = FakeChatDeviceKeys(pinnedKey = peerKey)
        val (viewModel, _) = createViewModel(encrypted = true, deviceKeys = keys)
        conversations.conversation.value = AppResult.Success(preview())
        messages.timeline.emit(timeline())
        advanceUntilIdle()
        assertFalse(viewModel.securityState.value.security?.isVerified == true)
        assertTrue(viewModel.securityState.value.security?.isPeerIdentified == true)

        viewModel.onAction(ChatAction.SendMessage("First encrypted message"))
        advanceUntilIdle()
        assertEquals<List<MessageDraft>>(listOf(MessageDraft.Text("First encrypted message")), messages.sent)
        assertFalse(viewModel.securityState.value.security?.isDialogVisible == true)
        assertFalse(viewModel.securityState.value.security?.isVerified == true, "sending is not identity verification")

        val number = assertNotNull(viewModel.securityState.value.security?.safetyNumber)
        // The old self-entry action cannot create a verification outside an exceptional flow.
        viewModel.onAction(ChatAction.VerifySafetyNumber(number))
        advanceUntilIdle()
        assertFalse(viewModel.securityState.value.security?.isVerified == true)

        viewModel.onAction(ChatAction.OpenSecurityDialog) // The user opts to compare later.
        advanceUntilIdle()
        assertTrue(viewModel.securityState.value.security?.isDialogVisible == true)
        viewModel.onAction(ChatAction.VerifySafetyNumber(number))
        viewModel.onAction(ChatAction.RecordManualComparison(number.take(16)))
        advanceUntilIdle()
        assertFalse(viewModel.securityState.value.security?.isVerified == true)
        viewModel.onAction(ChatAction.RecordManualComparison(number))
        advanceUntilIdle()
        assertTrue(viewModel.securityState.value.security?.isVerified == true)
        assertFalse(viewModel.securityState.value.security?.isDialogVisible == true)

        viewModel.onAction(ChatAction.OpenSecurityDialog)
        viewModel.onAction(ChatAction.ReportSafetyNumberMismatch)
        advanceUntilIdle()
        assertTrue(viewModel.securityState.value.security?.isRejected == true)
        viewModel.onAction(ChatAction.DismissSecurityDialog)
        viewModel.onAction(ChatAction.SendMessage("not after a reported mismatch"))
        advanceUntilIdle()
        assertEquals(1, messages.sent.size)

        viewModel.onAction(ChatAction.OpenSecurityDialog)
        viewModel.onAction(ChatAction.RecordManualComparison(number))
        viewModel.onAction(ChatAction.VerifySafetyNumber("0".repeat(number.length)))
        advanceUntilIdle()
        assertTrue(viewModel.securityState.value.security?.isRejected == true)
        viewModel.onAction(ChatAction.VerifySafetyNumber(number))
        advanceUntilIdle()
        assertTrue(viewModel.securityState.value.security?.isVerified == true)
        assertEquals(1, messages.sent.size, "comparison never releases an old or blocked draft")
        viewModel.onAction(ChatAction.SendMessage("After comparison"))
        advanceUntilIdle()
        assertEquals(2, messages.sent.size)
    }

    @Test
    fun missingFirstKeyDoesNotOpenMandatoryVerificationOrSend() = runTest(dispatcher) {
        cryptoPlatform.ensureIdentity()
        val (viewModel, effects) = createViewModel(encrypted = true, deviceKeys = FakeChatDeviceKeys())
        conversations.conversation.value = AppResult.Success(preview())
        messages.timeline.emit(timeline())
        advanceUntilIdle()
        assertNull(viewModel.securityState.value.security)

        viewModel.onAction(ChatAction.SendMessage("wait for an encryption key"))
        advanceUntilIdle()
        assertTrue(messages.sent.isEmpty())
        assertFalse(viewModel.securityState.value.security?.isDialogVisible == true)
        assertTrue(ChatEffect.EncryptionKeyPending in effects)
        assertFalse(ChatEffect.ShowMessageError(MessageError.VerificationRequired) in effects)
    }

    @Test
    fun rejectingASafetyNumberClearsPreviouslyOpenedPlaintextFromTheCache() = runTest(dispatcher) {
        val (row, key) = sealedIncoming()
        messages.participants = DirectMessageParticipants(UserId("me"), jane.id)
        messages.peerKeys = listOf(key)
        conversations.conversation.value = AppResult.Success(preview())
        val (viewModel, effects) = createViewModel(encrypted = true, deviceKeys = FakeChatDeviceKeys(pinnedKey = key))
        messages.timeline.emit(timeline(row))
        advanceUntilIdle()
        val openedRows = viewModel.state.value.items.filterIsInstance<MessageItemUi>()
        assertEquals(
            1,
            openedRows.size,
            "Expected the decrypted row to render; state=${viewModel.state.value}, effects=$effects, " +
                "peerKeyReadCounts=${messages.peerKeyReadCounts}, " +
                "participantAvailabilityReads=${messages.participantAvailabilityReads}",
        )
        assertEquals("hello without a QR scan", (openedRows.single().body as MessageBodyUi.Text).text)

        messages.peerKeys = emptyList()
        messages.peerKeyUntrusted = true
        viewModel.onAction(ChatAction.ReportSafetyNumberMismatch)
        advanceUntilIdle()

        val rejectedRows = viewModel.state.value.items.filterIsInstance<MessageItemUi>()
        assertEquals(
            1,
            rejectedRows.size,
            "Expected the rejected row to remain sealed; state=${viewModel.state.value}, effects=$effects, " +
                "peerKeyReadCounts=${messages.peerKeyReadCounts}, " +
                "participantAvailabilityReads=${messages.participantAvailabilityReads}",
        )
        assertEquals(MessageBodyUi.Encrypted, rejectedRows.single().body)
        assertTrue(ChatEffect.ShowDecryptionError(MessageError.KeyUntrusted) in effects)
    }

    @Test
    fun reportingAMismatchRevokesPriorTrustAndBlocksAnotherSend() = runTest(dispatcher) {
        cryptoPlatform.ensureIdentity()
        val key = CryptoPlatform().ensureIdentity().publicKey
        val number = cryptoPlatform.safetyNumberOf(key)!!
        cryptoPlatform.setDeviceTrusted(DeviceFingerprint(jane.id, "", number), trusted = true)
        val (viewModel, _) = createViewModel(encrypted = true, deviceKeys = FakeChatDeviceKeys(pinnedKey = key))
        conversations.conversation.value = AppResult.Success(preview())
        messages.timeline.emit(timeline())
        advanceUntilIdle()
        assertTrue(viewModel.securityState.value.security?.isVerified == true)

        viewModel.onAction(ChatAction.OpenSecurityDialog)
        viewModel.onAction(ChatAction.ReportSafetyNumberMismatch)
        advanceUntilIdle()
        assertFalse(viewModel.securityState.value.security?.isVerified == true)
        assertTrue(viewModel.securityState.value.security?.isMismatch == true)
        assertTrue(viewModel.securityState.value.security?.isRejected == true)
        viewModel.onAction(ChatAction.DismissSecurityDialog)
        viewModel.onAction(ChatAction.SendMessage("do not send"))
        advanceUntilIdle()
        assertTrue(messages.sent.isEmpty())
    }
}

/** Local-only E2EE state for chat tests; optionally supplies a pinned and changed peer key. */
private object NoQrCodeScanner : QrCodeScanner {
    override val isAvailable: Boolean = false

    override fun startScan(
        accentArgb: Long,
        title: String,
        subtitle: String,
        cancelLabel: String,
        callback: QrCodeScannerCallback,
    ) {
        error("The scanner is unavailable")
    }
}

private class ManualQrCodeScanner : QrCodeScanner {
    override val isAvailable: Boolean = true
    private var pending: QrCodeScannerCallback? = null

    override fun startScan(
        accentArgb: Long,
        title: String,
        subtitle: String,
        cancelLabel: String,
        callback: QrCodeScannerCallback,
    ) {
        pending = callback
    }

    fun deliver(code: String) {
        val callback = requireNotNull(pending)
        pending = null
        callback.onCode(code)
    }
}

internal class FakeChatDeviceKeys(
    private val encrypted: Boolean = true,
    var pinnedKey: String? = null,
    var pendingKey: String? = null,
) : E2eeDeviceKeys {
    private val keyRevision = MutableStateFlow(0)
    override fun observeKeyChanges(conversationId: ConversationId) = keyRevision.map { Unit }
    fun notifyKeyChanged() { keyRevision.value++ }

    override suspend fun publishDeviceKey() = Unit
    override suspend fun pinnedPeerKey(conversationId: ConversationId): String? = pinnedKey
    override suspend fun peerAccountOf(conversationId: ConversationId): UserId? = UserId("jane")
    override suspend fun isEndToEnd(conversationId: ConversationId): Boolean = encrypted
    override suspend fun pendingPeerKey(conversationId: ConversationId): String? = pendingKey
    override suspend fun refreshPeerKey(conversationId: ConversationId): String? = pendingKey
    override suspend fun acceptPeerKeyChange(conversationId: ConversationId, expectedPeerKey: String): String? {
        if (pendingKey != expectedPeerKey) return null
        pinnedKey = expectedPeerKey
        pendingKey = null
        notifyKeyChanged()
        return expectedPeerKey
    }
}
