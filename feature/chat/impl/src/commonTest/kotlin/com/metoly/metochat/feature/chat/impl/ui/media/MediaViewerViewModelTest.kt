@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.domain.connectivity.usecase.ObserveConnectivityUseCase
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationUseCase
import com.metoly.metochat.core.domain.media.usecase.DownloadMediaUseCase
import com.metoly.metochat.core.domain.media.usecase.GetOpenableFileUseCase
import com.metoly.metochat.core.domain.media.usecase.GetPlayableUrlUseCase
import com.metoly.metochat.core.domain.media.usecase.ObserveStoredMediaUseCase
import com.metoly.metochat.core.domain.media.usecase.SaveMediaToDeviceUseCase
import com.metoly.metochat.core.domain.message.MessageActionPolicy
import com.metoly.metochat.core.domain.message.usecase.DeleteMessageForEveryoneUseCase
import com.metoly.metochat.core.domain.message.usecase.DeleteMessagesForMeUseCase
import com.metoly.metochat.core.domain.message.usecase.LoadOlderMessagesUseCase
import com.metoly.metochat.core.domain.message.usecase.DecryptMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.ObserveConversationMediaUseCase
import com.metoly.metochat.core.domain.message.usecase.SendMessageUseCase
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaFileKind
import com.metoly.metochat.core.model.media.MediaSaveError
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.media.StoredMediaFile
import com.metoly.metochat.core.model.message.AudioAttachment
import com.metoly.metochat.core.model.message.AudioFileAttachment
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.ImageAttachment
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.OutgoingMessage
import com.metoly.metochat.core.model.message.OutgoingMessageStatus
import com.metoly.metochat.core.model.message.VideoAttachment
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.ui.time.DateLabel
import com.metoly.metochat.core.ui.time.MetoDateTimeFormatter
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeConnectivityRepository
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeConversationRepository
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeDeviceMediaSaver
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeMediaFileRepository
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeMediaRepository
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeMessageRepository
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.TimeZone

@OptIn(ExperimentalCoroutinesApi::class)
class MediaViewerViewModelTest {

    private val cryptoPlatform = CryptoPlatform()

    private val dispatcher = StandardTestDispatcher()
    private val conversationId = ConversationId("conversation")
    private val me = UserId("me")
    private val jane = UserProfile(id = UserId("jane"), username = "jane", displayName = "Jane Doe")
    private var now = Instant.parse("2026-10-09T12:00:00Z")

    private val conversations = FakeConversationRepository()
    private val messages = FakeMessageRepository()
    private val media = FakeMediaRepository()
    private val mediaFiles = FakeMediaFileRepository()
    private val downloadMedia = DownloadMediaUseCase(mediaFiles)
    private val saver = FakeDeviceMediaSaver()
    private val connectivity = FakeConnectivityRepository()

    private val photo = ImageAttachment(MediaSource.Remote("c/jane/single.jpg"), width = 1200, height = 800)
    private val albumPhotos = listOf(
        ImageAttachment(MediaSource.Remote("c/me/album-0.jpg")),
        ImageAttachment(MediaSource.Remote("c/me/album-1.jpg")),
    )
    private val video = VideoAttachment(MediaSource.Remote("c/jane/clip.mp4"), thumbnail = MediaSource.Remote("c/jane/clip-thumb.jpg"))

    /** Newest first: Jane's photo, my two-photo album, Jane's video. */
    private val photoMessage = message("photo", MessageContent.Image(photo), sentAt = now - 1.hours)
    private val albumMessage = message("album", MessageContent.MultiImage(albumPhotos), sender = me, sentAt = now - 2.hours)
    private val videoMessage = message("video", MessageContent.Video(video), sentAt = Instant.parse("2026-10-03T13:57:00Z"))

    private val voice = AudioAttachment(
        MediaSource.Remote("c/jane/voice.m4a"),
        durationMillis = 4_000,
        waveform = listOf(10, 90, 40),
        mimeType = "audio/mp4",
    )
    private val song = AudioFileAttachment(
        MediaSource.Remote("c/jane/song.mp3"),
        fileName = "Karadeniz.mp3",
        durationMillis = 213_000,
        // 4.9 MB
        sizeBytes = 5_138_022,
        mimeType = "audio/mpeg",
    )
    private val voiceMessage = message("voice", MessageContent.Audio(voice), sentAt = now - 3.hours)
    private val songMessage = message("song", MessageContent.AudioFile(song, caption = "Listen"), sentAt = now - 4.hours)

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun message(
        clientId: String,
        content: MessageContent,
        sender: UserId = jane.id,
        sentAt: Instant = now - 1.hours,
    ) = Message(
        id = MessageId("id-$clientId"),
        clientId = ClientMessageId(clientId),
        conversationId = conversationId,
        senderId = sender,
        content = content,
        sentAt = sentAt,
    )

    private fun timeline(
        vararg items: Message,
        outgoing: List<OutgoingMessage> = emptyList(),
        hasOlder: Boolean = false,
    ) = AppResult.Success(
        MessageTimeline(viewerId = me, messages = items.toList(), outgoing = outgoing, hasOlderMessages = hasOlder, isLoaded = true),
    )

    private fun TestScope.createViewModel(clientId: String, position: Int = 0): Pair<MediaViewerViewModel, List<MediaViewerEffect>> {
        val viewModel = MediaViewerViewModel(
            conversationId = conversationId,
            startClientId = clientId,
            startPosition = position,
            useCases = MediaViewerUseCases(
                observeConversationMedia = ObserveConversationMediaUseCase(
                    messages,
                    DecryptMessageUseCase(cryptoPlatform, messages),
                ),
                observeConversation = ObserveConversationUseCase(conversations),
                observeStoredMedia = ObserveStoredMediaUseCase(mediaFiles),
                loadOlderMessages = LoadOlderMessagesUseCase(messages),
                getPlayableUrl = GetPlayableUrlUseCase(media, mediaFiles),
                getOpenableFile = GetOpenableFileUseCase(downloadMedia),
                saveMediaToDevice = SaveMediaToDeviceUseCase(downloadMedia, mediaFiles, saver),
                sendMessage = SendMessageUseCase(messages),
                deleteMessageForEveryone = DeleteMessageForEveryoneUseCase(messages),
                deleteMessagesForMe = DeleteMessagesForMeUseCase(messages),
                observeConnectivity = ObserveConnectivityUseCase(connectivity),
            ),
            clock = object : Clock {
                override fun now(): Instant = now
            },
            timeZone = { TimeZone.UTC },
        )
        val effects = mutableListOf<MediaViewerEffect>()
        backgroundScope.launch { viewModel.state.collect {} }
        // Start collecting immediately: advanceUntilIdle does not drain background-scope tasks.
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.effects.collect { effects += it } }
        return viewModel to effects
    }

    private fun MediaViewerViewModel.page(key: String): MediaPageUi = state.value.pages.first { it.key == key }

    @Test
    fun opensAtTheTappedPhotoWithAllMediaNewestFirst() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(clientId = "album", position = 0)
        assertTrue(viewModel.state.value.isLoading)

        conversations.conversation.value = AppResult.Success(ConversationPreview(id = conversationId, peer = jane, lastActivityAt = now))
        messages.timeline.emit(timeline(photoMessage, albumMessage, videoMessage))
        advanceUntilIdle()

        val state = viewModel.state.value
        assertFalse(state.isLoading)
        assertEquals(listOf("photo:0", "album:1", "album:0", "video:0"), state.pages.map { it.key })
        assertEquals(2, state.startPage)
        assertEquals("Jane Doe", state.peerName)

        val single = state.pages.first()
        assertFalse(single.isMine)
        assertEquals(DateLabel.Today, single.sentDay)
        assertEquals(MetoDateTimeFormatter.time(now - 1.hours, TimeZone.UTC), single.sentTime)
        assertEquals(MediaContentUi.Photo(photo.source, 1200, 800), single.content)
        assertTrue(single.canReply)
        assertTrue(single.canDelete)
        assertTrue(state.pages[2].isMine)
        // Videos wait for their streaming URL until shown.
        assertEquals(MediaContentUi.Video(thumbnail = video.thumbnail), state.pages[3].content)
        assertEquals(0, messages.olderLoads)
    }

    @Test
    fun aMissingStartNeverOpensAnUnrelatedPhoto() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel(clientId = "long-ago")
        messages.timeline.emit(timeline(photoMessage, hasOlder = true))
        advanceUntilIdle()

        assertFalse(viewModel.state.value.isLoading)
        assertEquals(MessageError.Unknown, viewModel.state.value.initialError)
        assertTrue(viewModel.state.value.pages.isEmpty())
        assertTrue(effects.isEmpty())
        assertEquals(10, messages.olderLoads)
    }

    @Test
    fun missingStartAtEndOfHistoryIsReportedAsNotFound() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(clientId = "missing")
        messages.timeline.emit(timeline(photoMessage))
        advanceUntilIdle()
        assertEquals(MessageError.MessageNotFound, viewModel.state.value.initialError)
        assertTrue(viewModel.state.value.pages.isEmpty())
        assertEquals(0, messages.olderLoads)
    }

    @Test
    fun initialObservationFailureCanRecoverWithoutOpeningTheWrongItem() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(clientId = "photo")
        messages.timeline.emit(AppResult.Failure(MessageError.Network))
        advanceUntilIdle()
        assertEquals(MessageError.Network, viewModel.state.value.initialError)
        assertFalse(viewModel.state.value.isLoading)

        messages.timeline.emit(timeline(photoMessage))
        advanceUntilIdle()
        assertNull(viewModel.state.value.initialError)
        assertEquals("photo:0", viewModel.state.value.pages[viewModel.state.value.startPage].key)
    }

    @Test
    fun retryingAnInitialObservationStartsTheObservationAgain() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(clientId = "photo")
        messages.timeline.emit(AppResult.Failure(MessageError.Network))
        advanceUntilIdle()
        assertEquals(MessageError.Network, viewModel.state.value.initialError)
        viewModel.onAction(MediaViewerAction.RetryOpening)
        messages.timeline.emit(timeline(photoMessage))
        advanceUntilIdle()
        assertNull(viewModel.state.value.initialError)
        assertEquals("photo:0", viewModel.state.value.pages[viewModel.state.value.startPage].key)
    }

    @Test
    fun aFailedStartSearchCanBeRetriedAndFindTheRequestedItem() = runTest(dispatcher) {
        messages.olderResult = AppResult.Failure(MessageError.Network)
        val (viewModel, _) = createViewModel(clientId = "video")
        messages.timeline.emit(timeline(photoMessage, hasOlder = true))
        advanceUntilIdle()
        assertEquals(MessageError.Network, viewModel.state.value.initialError)

        messages.olderResult = AppResult.Success(Unit)
        viewModel.onAction(MediaViewerAction.RetryOpening)
        messages.timeline.emit(timeline(photoMessage, videoMessage))
        advanceUntilIdle()
        assertNull(viewModel.state.value.initialError)
        assertEquals("video:0", viewModel.state.value.pages[viewModel.state.value.startPage].key)
    }

    @Test
    fun olderMediaLoadNearTheOldestPageAndAFailureWaitsForTheNextSwipe() = runTest(dispatcher) {
        messages.olderResult = AppResult.Failure(MessageError.Network)
        val (viewModel, _) = createViewModel(clientId = "photo")

        messages.timeline.emit(timeline(photoMessage, albumMessage, hasOlder = true))
        advanceUntilIdle()
        assertEquals(1, messages.olderLoads)

        viewModel.onAction(MediaViewerAction.PageSettled("album:1"))
        advanceUntilIdle()
        assertEquals(2, messages.olderLoads)
    }

    @Test
    fun aVideoGetsItsStreamingUrlWhenShown() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(clientId = "video")
        messages.timeline.emit(timeline(videoMessage))
        advanceUntilIdle()

        viewModel.onAction(MediaViewerAction.ResolvePlayback("video:0"))
        advanceUntilIdle()

        assertEquals(
            MediaContentUi.Video(thumbnail = video.thumbnail, playableUri = "https://storage.test/signed"),
            viewModel.page("video:0").content,
        )
    }

    @Test
    fun playerRetryResolvesAgainAndChangesRevisionEvenWhenUrlIsTheSame() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(clientId = "video")
        messages.timeline.emit(timeline(videoMessage))
        advanceUntilIdle()
        viewModel.onAction(MediaViewerAction.ResolvePlayback("video:0"))
        advanceUntilIdle()
        val original = viewModel.page("video:0").content as MediaContentUi.Video

        viewModel.onAction(MediaViewerAction.ResolvePlayback("video:0", force = true))
        advanceUntilIdle()
        val retried = viewModel.page("video:0").content as MediaContentUi.Video
        assertEquals(original.playableUri, retried.playableUri)
        assertEquals(original.playbackRevision + 1, retried.playbackRevision)
        assertEquals(listOf("c/jane/clip.mp4", "c/jane/clip.mp4"), media.playbackRequests)
        assertEquals(listOf(false, true), media.playbackRefreshRequests)

        viewModel.onAction(MediaViewerAction.ResolvePlayback("video:0"))
        advanceUntilIdle()
        assertEquals(2, media.playbackRequests.size)
    }

    @Test
    fun playerRetryStillPrefersAnExistingLocalCopy() = runTest(dispatcher) {
        mediaFiles.localCopies["c/jane/clip.mp4"] = "/files/clip.mp4"
        val (viewModel, _) = createViewModel(clientId = "video")
        messages.timeline.emit(timeline(videoMessage))
        advanceUntilIdle()
        viewModel.onAction(MediaViewerAction.ResolvePlayback("video:0"))
        advanceUntilIdle()
        viewModel.onAction(MediaViewerAction.ResolvePlayback("video:0", force = true))
        advanceUntilIdle()
        val retried = viewModel.page("video:0").content as MediaContentUi.Video
        assertEquals("/files/clip.mp4", retried.playableUri)
        assertEquals(1L, retried.playbackRevision)
        assertTrue(media.playbackRequests.isEmpty())
    }

    @Test
    fun failedPlayerRetryKeepsItsRevisionForTheNextUrlAttempt() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(clientId = "video")
        messages.timeline.emit(timeline(videoMessage))
        advanceUntilIdle()
        viewModel.onAction(MediaViewerAction.ResolvePlayback("video:0"))
        advanceUntilIdle()
        media.playbackResult = AppResult.Failure(MediaError.Network)
        viewModel.onAction(MediaViewerAction.ResolvePlayback("video:0", force = true))
        advanceUntilIdle()
        val failure = viewModel.page("video:0").content as MediaContentUi.Video
        assertTrue(failure.isUnavailable)
        assertEquals(1L, failure.playbackRevision)
        media.playbackResult = AppResult.Success("https://storage.test/signed")
        viewModel.onAction(MediaViewerAction.ResolvePlayback("video:0"))
        advanceUntilIdle()
        val recovered = viewModel.page("video:0").content as MediaContentUi.Video
        assertEquals(1L, recovered.playbackRevision)
        assertEquals("https://storage.test/signed", recovered.playableUri)
    }

    @Test
    fun aVideoWithoutUrlIsUnavailable() = runTest(dispatcher) {
        media.playbackResult = AppResult.Failure(MediaError.NotFound)
        val (viewModel, _) = createViewModel(clientId = "video")
        messages.timeline.emit(timeline(videoMessage))
        advanceUntilIdle()

        viewModel.onAction(MediaViewerAction.ResolvePlayback("video:0"))
        advanceUntilIdle()

        assertEquals(MediaContentUi.Video(thumbnail = video.thumbnail, isUnavailable = true), viewModel.page("video:0").content)
    }

    @Test
    fun repeatedResolutionRequestsShareOneInFlightAttempt() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        media.playbackGate = gate
        val (viewModel, _) = createViewModel(clientId = "video")
        messages.timeline.emit(timeline(videoMessage))
        advanceUntilIdle()
        viewModel.onAction(MediaViewerAction.ResolvePlayback("video:0"))
        viewModel.onAction(MediaViewerAction.ResolvePlayback("video:0"))
        advanceUntilIdle()
        assertEquals(listOf("c/jane/clip.mp4"), media.playbackRequests)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals("https://storage.test/signed", (viewModel.page("video:0").content as MediaContentUi.Video).playableUri)
    }

    @Test
    fun forcedRetryDuringAnExistingResolutionRunsAfterItCompletes() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        media.playbackGate = gate
        val (viewModel, _) = createViewModel(clientId = "song")
        messages.timeline.emit(timeline(songMessage))
        advanceUntilIdle()
        viewModel.onAction(MediaViewerAction.ResolvePlayback("song:0"))
        advanceUntilIdle()
        viewModel.onAction(MediaViewerAction.ResolvePlayback("song:0", force = true))
        viewModel.onAction(MediaViewerAction.ResolvePlayback("song:0", force = true))
        assertEquals(listOf(false), media.playbackRefreshRequests)
        gate.complete(Unit)
        advanceUntilIdle()
        val result = viewModel.page("song:0").content as MediaContentUi.Audio
        assertEquals(listOf(false, true), media.playbackRefreshRequests)
        assertEquals(1L, result.playbackRevision)
        assertEquals("https://storage.test/signed", result.playableUri)
    }

    @Test
    fun retryingADifferentPageDoesNotChangeAResolutionGeneration() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        media.playbackGate = gate
        val (viewModel, _) = createViewModel(clientId = "song")
        messages.timeline.emit(timeline(songMessage, videoMessage))
        advanceUntilIdle()
        viewModel.onAction(MediaViewerAction.ResolvePlayback("song:0"))
        viewModel.onAction(MediaViewerAction.ResolvePlayback("video:0", force = true))
        advanceUntilIdle()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(0L, (viewModel.page("song:0").content as MediaContentUi.Audio).playbackRevision)
        assertEquals(1L, (viewModel.page("video:0").content as MediaContentUi.Video).playbackRevision)
    }

    @Test
    fun aSourceChangedDuringResolutionIsResolvedAgain() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        media.playbackGate = gate
        val oldVideo = videoMessage.copy(content = MessageContent.Video(video.copy(source = MediaSource.Remote("old.mp4"))))
        val (viewModel, _) = createViewModel(clientId = "video")
        messages.timeline.emit(timeline(oldVideo))
        advanceUntilIdle()
        viewModel.onAction(MediaViewerAction.ResolvePlayback("video:0"))
        advanceUntilIdle()
        messages.timeline.emit(timeline(videoMessage))
        advanceUntilIdle()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("old.mp4", "c/jane/clip.mp4"), media.playbackRequests)
        assertEquals("https://storage.test/signed", (viewModel.page("video:0").content as MediaContentUi.Video).playableUri)
    }

    @Test
    fun aFailedVideoUrlCanBeExplicitlyRetried() = runTest(dispatcher) {
        media.playbackResult = AppResult.Failure(MediaError.Network)
        val (viewModel, _) = createViewModel(clientId = "video")
        messages.timeline.emit(timeline(videoMessage))
        advanceUntilIdle()
        viewModel.onAction(MediaViewerAction.ResolvePlayback("video:0"))
        advanceUntilIdle()
        assertTrue((viewModel.page("video:0").content as MediaContentUi.Video).isUnavailable)

        media.playbackResult = AppResult.Success("https://storage.test/new")
        viewModel.onAction(MediaViewerAction.ResolvePlayback("video:0"))
        advanceUntilIdle()
        val videoPage = viewModel.page("video:0").content as MediaContentUi.Video
        assertFalse(videoPage.isUnavailable)
        assertEquals("https://storage.test/new", videoPage.playableUri)
    }

    @Test
    fun aConfirmedVideoDoesNotReuseItsTemporaryLocalUri() = runTest(dispatcher) {
        val pending = OutgoingMessage(
            clientId = ClientMessageId("video"), conversationId = conversationId,
            content = MessageContent.Video(VideoAttachment(MediaSource.Local("/cache/pending.mp4"))),
            createdAt = now, status = OutgoingMessageStatus.Sending,
        )
        val (viewModel, _) = createViewModel(clientId = "video")
        messages.timeline.emit(timeline(outgoing = listOf(pending)))
        advanceUntilIdle()
        viewModel.onAction(MediaViewerAction.ResolvePlayback("video:0"))
        advanceUntilIdle()
        assertEquals("/cache/pending.mp4", (viewModel.page("video:0").content as MediaContentUi.Video).playableUri)

        messages.timeline.emit(timeline(videoMessage))
        advanceUntilIdle()
        assertNull((viewModel.page("video:0").content as MediaContentUi.Video).playableUri)
        viewModel.onAction(MediaViewerAction.ResolvePlayback("video:0"))
        advanceUntilIdle()
        assertEquals("https://storage.test/signed", (viewModel.page("video:0").content as MediaContentUi.Video).playableUri)
    }

    @Test
    fun audioRetryCarriesItsGenerationAcrossASourceReplacement() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(clientId = "song")
        messages.timeline.emit(timeline(songMessage))
        advanceUntilIdle()
        viewModel.onAction(MediaViewerAction.ResolvePlayback("song:0"))
        advanceUntilIdle()
        val original = viewModel.page("song:0").content as MediaContentUi.Audio
        val gate = CompletableDeferred<Unit>()
        media.playbackGate = gate
        viewModel.onAction(MediaViewerAction.ResolvePlayback("song:0", force = true))
        advanceUntilIdle()

        val updatedSong = songMessage.copy(
            content = MessageContent.AudioFile(song.copy(source = MediaSource.Remote("new-song.mp3")), caption = "Listen"),
        )
        messages.timeline.emit(timeline(updatedSong))
        advanceUntilIdle()
        gate.complete(Unit)
        advanceUntilIdle()
        val recovered = viewModel.page("song:0").content as MediaContentUi.Audio
        assertEquals(original.playableUri, recovered.playableUri)
        assertTrue(recovered.playbackRevision > original.playbackRevision)
        assertEquals(listOf("c/jane/song.mp3", "c/jane/song.mp3", "new-song.mp3"), media.playbackRequests)
        assertEquals(listOf(false, true, false), media.playbackRefreshRequests)
    }

    @Test
    fun aFailedSoundUrlCanBeExplicitlyRetried() = runTest(dispatcher) {
        media.playbackResult = AppResult.Failure(MediaError.Network)
        val (viewModel, _) = createViewModel(clientId = "song")
        messages.timeline.emit(timeline(songMessage))
        advanceUntilIdle()
        viewModel.onAction(MediaViewerAction.ResolvePlayback("song:0"))
        advanceUntilIdle()
        assertTrue((viewModel.page("song:0").content as MediaContentUi.Audio).isUnavailable)

        media.playbackResult = AppResult.Success("https://storage.test/new")
        viewModel.onAction(MediaViewerAction.ResolvePlayback("song:0"))
        advanceUntilIdle()
        val songPage = viewModel.page("song:0").content as MediaContentUi.Audio
        assertFalse(songPage.isUnavailable)
        assertEquals("https://storage.test/new", songPage.playableUri)
    }

    @Test
    fun voiceMessagesAndAudioFilesArePagesThatPlayOnceTheirUrlIsFetched() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(clientId = "song")
        messages.timeline.emit(timeline(voiceMessage, songMessage, photoMessage))
        advanceUntilIdle()

        assertEquals(listOf("voice:0", "song:0", "photo:0"), viewModel.state.value.pages.map { it.key })
        assertEquals(1, viewModel.state.value.startPage)
        assertEquals(
            MediaContentUi.Audio(
                isVoice = true,
                fileName = null,
                durationMillis = 4_000,
                details = "",
                waveform = persistentListOf(10, 90, 40),
            ),
            viewModel.page("voice:0").content,
        )
        val songPage = viewModel.page("song:0")
        assertEquals(
            MediaContentUi.Audio(
                isVoice = false,
                fileName = "Karadeniz.mp3",
                durationMillis = 213_000,
                details = "MP3 · 4.9 MB",
                waveform = persistentListOf(),
            ),
            songPage.content,
        )
        assertTrue(songPage.canReply)

        viewModel.onAction(MediaViewerAction.ResolvePlayback("song:0"))
        advanceUntilIdle()

        assertEquals("https://storage.test/signed", (viewModel.page("song:0").content as MediaContentUi.Audio).playableUri)
        assertNull((viewModel.page("voice:0").content as MediaContentUi.Audio).playableUri)
    }

    @Test
    fun soundIsSavedThroughTheSaveDialogNotTheGallery() = runTest(dispatcher) {
        mediaFiles.downloadResult = AppResult.Success("/files/media/song/Karadeniz.mp3")
        val (viewModel, effects) = createViewModel(clientId = "song")
        messages.timeline.emit(timeline(voiceMessage, songMessage))
        advanceUntilIdle()

        viewModel.onAction(MediaViewerAction.Save("song:0"))
        advanceUntilIdle()

        assertTrue(saver.saved.isEmpty())
        assertEquals(listOf("c/jane/song.mp3"), mediaFiles.downloads)
        // An audio file keeps the name it was sent with.
        assertEquals(
            listOf<MediaViewerEffect>(MediaViewerEffect.SaveFileAs("/files/media/song/Karadeniz.mp3", "Karadeniz.mp3")),
            effects,
        )
        assertTrue(viewModel.state.value.busyKeys.isEmpty())

        viewModel.onAction(MediaViewerAction.Save("voice:0"))
        advanceUntilIdle()

        // A voice message is named after when it was sent.
        assertEquals("MetoChat-20261009-090000.m4a", mediaFiles.downloadNames.last())
    }

    @Test
    fun aFailedSoundDownloadIsReported() = runTest(dispatcher) {
        mediaFiles.downloadResult = AppResult.Failure(MediaError.NotFound)
        val (viewModel, effects) = createViewModel(clientId = "song")
        messages.timeline.emit(timeline(songMessage))
        advanceUntilIdle()

        viewModel.onAction(MediaViewerAction.Save("song:0"))
        advanceUntilIdle()

        assertEquals(listOf<MediaViewerEffect>(MediaViewerEffect.SaveFailed(MediaSaveError.NotFound)), effects)
    }

    @Test
    fun savingDownloadsThePhotoAndAddsItToTheGallery() = runTest(dispatcher) {
        mediaFiles.downloadResult = AppResult.Success("/files/media/video/MetoChat-20261003-135700.mp4")
        val (viewModel, effects) = createViewModel(clientId = "video")
        messages.timeline.emit(timeline(videoMessage))
        advanceUntilIdle()

        viewModel.onAction(MediaViewerAction.Save("video:0"))
        advanceUntilIdle()

        assertEquals(listOf("c/jane/clip.mp4"), mediaFiles.downloads)
        assertEquals(
            listOf(Triple("/files/media/video/MetoChat-20261003-135700.mp4", "MetoChat-20261003-135700.mp4", true)),
            saver.saved,
        )
        // The gallery save is remembered next to the file, so it is not offered again as new.
        assertEquals(listOf("c/jane/clip.mp4"), mediaFiles.savedToDevice)
        advanceUntilIdle()
        assertTrue(viewModel.page("video:0").isSavedToDevice)
        assertEquals(listOf<MediaViewerEffect>(MediaViewerEffect.Saved), effects)
        assertTrue(viewModel.state.value.busyKeys.isEmpty())
    }

    @Test
    fun aFileAlreadySavedOnThisDeviceSaysSo() = runTest(dispatcher) {
        mediaFiles.stored.value = listOf(
            StoredMediaFile(
                path = "c/jane/single.jpg",
                localPath = "/files/media/c_jane_single.jpg/MetoChat-20261009-110000.jpg",
                fileName = "MetoChat-20261009-110000.jpg",
                kind = MediaFileKind.Image,
                mimeType = "image/jpeg",
                sizeBytes = 486_000,
                downloadedAtMicros = now.epochSeconds * 1_000_000,
                savedToDevice = true,
            ),
        )
        val (viewModel, _) = createViewModel(clientId = "photo")
        messages.timeline.emit(timeline(photoMessage, albumMessage))
        advanceUntilIdle()

        // The photo that is in the gallery says so; the album's, which nobody saved, still offers to be.
        assertTrue(viewModel.page("photo:0").isSavedToDevice)
        assertFalse(viewModel.page("album:0").isSavedToDevice)
    }

    @Test
    fun aFailedDownloadIsReportedAndNothingIsSaved() = runTest(dispatcher) {
        mediaFiles.downloadResult = AppResult.Failure(MediaError.Network)
        val (viewModel, effects) = createViewModel(clientId = "photo")
        messages.timeline.emit(timeline(photoMessage))
        advanceUntilIdle()

        viewModel.onAction(MediaViewerAction.Save("photo:0"))
        advanceUntilIdle()

        assertTrue(saver.saved.isEmpty())
        assertEquals(listOf<MediaViewerEffect>(MediaViewerEffect.SaveFailed(MediaSaveError.Network)), effects)
    }

    @Test
    fun albumPhotosAreSavedUnderTheirOwnNames() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(clientId = "album", position = 1)
        messages.timeline.emit(timeline(albumMessage))
        advanceUntilIdle()

        viewModel.onAction(MediaViewerAction.Save("album:1"))
        advanceUntilIdle()

        assertEquals("MetoChat-20261009-100000-2.jpg", saver.saved.single().second)
    }

    @Test
    fun sharingHandsTheDownloadedFileToTheScreen() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel(clientId = "photo")
        messages.timeline.emit(timeline(photoMessage))
        advanceUntilIdle()

        viewModel.onAction(MediaViewerAction.Share("photo:0"))
        advanceUntilIdle()

        assertEquals(listOf<MediaViewerEffect>(MediaViewerEffect.ShareFile("/files/media/c_u_1_0.pdf/file.pdf")), effects)
    }

    @Test
    fun deletingAnAlbumPhotoAsksFirstAndDeletesTheMessageForEveryone() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(clientId = "album")
        messages.timeline.emit(timeline(albumMessage))
        advanceUntilIdle()

        viewModel.onAction(MediaViewerAction.Delete("album:0"))
        advanceUntilIdle()
        assertEquals(
            MediaDeletionUi(key = "album:0", messageId = "id-album", canDeleteForEveryone = true, albumSize = 2),
            viewModel.state.value.deletion,
        )

        viewModel.onAction(MediaViewerAction.ConfirmDeletion(forEveryone = true))
        advanceUntilIdle()
        assertNull(viewModel.state.value.deletion)
        assertEquals(listOf(MessageId("id-album")), messages.deletedForEveryone)
    }

    @Test
    fun othersMediaAreOnlyDeletedForMe() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(clientId = "photo")
        messages.timeline.emit(timeline(photoMessage))
        advanceUntilIdle()

        viewModel.onAction(MediaViewerAction.Delete("photo:0"))
        advanceUntilIdle()
        assertFalse(viewModel.state.value.deletion?.canDeleteForEveryone ?: true)

        // Even if asked, it cannot be deleted for everyone.
        viewModel.onAction(MediaViewerAction.ConfirmDeletion(forEveryone = true))
        advanceUntilIdle()
        assertTrue(messages.deletedForEveryone.isEmpty())
        assertEquals(listOf(listOf(MessageId("id-photo"))), messages.deletedForMe)
    }

    @Test
    fun aReplyQuotesTheShownPhotoAndClosesTheViewer() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel(clientId = "album", position = 1)
        messages.timeline.emit(timeline(albumMessage))
        advanceUntilIdle()

        viewModel.onAction(MediaViewerAction.SendReply("album:1", "Lovely"))
        advanceUntilIdle()

        assertEquals(listOf<MessageDraft>(MessageDraft.Text("Lovely")), messages.sent)
        val quote = messages.replies.single()
        assertEquals(MessageId("id-album"), quote?.messageId)
        assertEquals(albumPhotos[1].source, quote?.thumbnail)
        assertEquals(listOf<MediaViewerEffect>(MediaViewerEffect.ReplySent), effects)
    }

    @Test
    fun aReplyCannotBeEnqueuedTwiceBeforeTheScreenCloses() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel(clientId = "photo")
        messages.timeline.emit(timeline(photoMessage))
        advanceUntilIdle()
        viewModel.onAction(MediaViewerAction.SendReply("photo:0", "Hello"))
        viewModel.onAction(MediaViewerAction.SendReply("photo:0", "Hello"))
        advanceUntilIdle()
        assertEquals(listOf<MessageDraft>(MessageDraft.Text("Hello")), messages.sent)
        assertEquals(listOf<MediaViewerEffect>(MediaViewerEffect.ReplySent), effects)
    }

    @Test
    fun invalidReplyDoesNotCloseTheViewer() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel(clientId = "photo")
        messages.timeline.emit(timeline(photoMessage))
        advanceUntilIdle()
        viewModel.onAction(MediaViewerAction.SendReply("photo:0", "x".repeat(20_000)))
        advanceUntilIdle()
        assertTrue(messages.sent.isEmpty())
        assertTrue(effects.single() is MediaViewerEffect.ShowMessageError)
    }

    @Test
    fun unsentMediaCannotBeRepliedToOrDeleted() = runTest(dispatcher) {
        val pending = OutgoingMessage(
            clientId = ClientMessageId("pending"),
            conversationId = conversationId,
            content = MessageContent.Image(ImageAttachment(MediaSource.Local("/cache/pending.jpg"))),
            createdAt = now,
            status = OutgoingMessageStatus.Sending,
        )
        val (viewModel, _) = createViewModel(clientId = "pending")
        messages.timeline.emit(timeline(photoMessage, outgoing = listOf(pending)))
        advanceUntilIdle()

        val page = viewModel.page("pending:0")
        assertTrue(page.isMine)
        assertFalse(page.canReply)
        assertFalse(page.canDelete)
    }

    @Test
    fun deletingForEveryoneWhileOfflineIsRefusedAndKeepsTheDialogOpen() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel(clientId = "album")
        messages.timeline.emit(timeline(albumMessage))
        connectivity.isOnline.value = false
        advanceUntilIdle()

        assertTrue(viewModel.state.value.isOffline)
        viewModel.onAction(MediaViewerAction.Delete("album:0"))
        advanceUntilIdle()
        assertEquals(
            MediaDeletionUi(key = "album:0", messageId = "id-album", canDeleteForEveryone = true, albumSize = 2),
            viewModel.state.value.deletion,
        )

        viewModel.onAction(MediaViewerAction.ConfirmDeletion(forEveryone = true))
        advanceUntilIdle()
        assertTrue(messages.deletedForEveryone.isEmpty())
        assertTrue(messages.deletedForMe.isEmpty())
        assertEquals(
            MediaDeletionUi(key = "album:0", messageId = "id-album", canDeleteForEveryone = true, albumSize = 2),
            viewModel.state.value.deletion,
        )
        assertEquals(listOf<MediaViewerEffect>(MediaViewerEffect.ShowMessageError(MessageError.Network)), effects)

        connectivity.isOnline.value = true
        advanceUntilIdle()
        assertFalse(viewModel.state.value.isOffline)

        viewModel.onAction(MediaViewerAction.ConfirmDeletion(forEveryone = true))
        advanceUntilIdle()
        assertNull(viewModel.state.value.deletion)
        assertEquals(listOf(MessageId("id-album")), messages.deletedForEveryone)
    }

    @Test
    fun reconnectingAfterDeleteWindowExpiresDropsDeleteForEveryoneFromOpenDialog() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(clientId = "album")
        messages.timeline.emit(timeline(albumMessage))
        connectivity.isOnline.value = false
        advanceUntilIdle()

        viewModel.onAction(MediaViewerAction.Delete("album:0"))
        advanceUntilIdle()
        assertEquals(
            MediaDeletionUi(key = "album:0", messageId = "id-album", canDeleteForEveryone = true, albumSize = 2),
            viewModel.state.value.deletion,
        )

        // The 48-hour delete-for-everyone window expires while offline.
        now = albumMessage.sentAt + MessageActionPolicy.DELETE_FOR_EVERYONE_WINDOW + 1.seconds
        connectivity.isOnline.value = true
        advanceUntilIdle()
        assertEquals(
            MediaDeletionUi(key = "album:0", messageId = "id-album", canDeleteForEveryone = false, albumSize = 2),
            viewModel.state.value.deletion,
        )
    }

    @Test
    fun theViewerClosesWhenTheLastMediaIsGone() = runTest(dispatcher) {
        val (_, effects) = createViewModel(clientId = "photo")
        messages.timeline.emit(timeline(photoMessage))
        advanceUntilIdle()

        messages.timeline.emit(timeline(message("text", MessageContent.Text("Oops"))))
        advanceUntilIdle()

        assertEquals(listOf<MediaViewerEffect>(MediaViewerEffect.Close), effects)
    }
}
