@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.forward

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.domain.connectivity.usecase.ObserveConnectivityUseCase
import com.metoly.metochat.core.domain.conversation.usecase.LoadMoreConversationsUseCase
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationsUseCase
import com.metoly.metochat.core.domain.conversation.usecase.SearchConversationsUseCase
import com.metoly.metochat.core.domain.media.usecase.DownloadMediaUseCase
import com.metoly.metochat.core.domain.message.usecase.DecryptMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.ForwardMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.SendMessageUseCase
import com.metoly.metochat.core.model.conversation.ConversationCursor
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationList
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeConnectivityRepository
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeConversationRepository
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeMediaFileRepository
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeMessageRepository
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class ForwardViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val cryptoPlatform = CryptoPlatform()
    private val source = storedTextMessage()
    private lateinit var conversations: FakeConversationRepository
    private lateinit var messages: FakeMessageRepository
    private lateinit var mediaFiles: FakeMediaFileRepository
    private lateinit var connectivity: FakeConnectivityRepository

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        conversations = FakeConversationRepository()
        messages = FakeMessageRepository()
        mediaFiles = FakeMediaFileRepository()
        connectivity = FakeConnectivityRepository()
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun TestScope.createViewModel(
        stored: List<ConversationPreview> = listOf(directChat("c1"), groupChat("g1", title = "Team")),
        source: Message = this@ForwardViewModelTest.source,
    ): Pair<ForwardViewModel, List<ForwardEffect>> {
        conversations.conversations.value =
            AppResult.Success(PagedList(items = stored, hasMore = true, isLoaded = true))
        // The picker forwards a message the device holds, so the store has to hold it.
        messages.stored[source.id] = source
        val viewModel = ForwardViewModel(
            sourceMessageId = source.id.value,
            observeConversations = ObserveConversationsUseCase(conversations),
            loadMoreConversations = LoadMoreConversationsUseCase(conversations),
            searchConversations = SearchConversationsUseCase(conversations),
            observeConnectivity = ObserveConnectivityUseCase(connectivity),
            forwardMessage = ForwardMessageUseCase(
                repository = messages,
                sendMessage = SendMessageUseCase(messages),
                downloadMedia = DownloadMediaUseCase(mediaFiles),
                decryptMessage = DecryptMessageUseCase(cryptoPlatform, messages),
            ),
        )
        val effects = mutableListOf<ForwardEffect>()
        backgroundScope.launch { viewModel.state.collect {} }
        backgroundScope.launch { viewModel.effects.collect { effects += it } }
        return viewModel to effects
    }

    @Test
    fun theStoredChatsAreListedAsTargets() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf("c1", "g1"), state.targets.map { it.conversationId })
        assertFalse(state.isLoading)
        assertTrue(state.canLoadMore)
        assertNull(state.forwardingTargetId)
    }

    @Test
    fun aTermIsAskedOfTheServerNotMatchedAgainstTheStoredPages() = runTest(dispatcher) {
        conversations.searchResult = AppResult.Success(SearchPage(items = listOf(groupChat("g9", title = "Jane's team"))))
        val (viewModel, _) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(ForwardAction.QueryChanged("jane"))
        advanceUntilIdle()

        // One term asks both lists the Chats tab has: an archived chat is a target too.
        assertEquals(listOf("jane", "jane"), conversations.searches)
        assertEquals(listOf(ConversationList.Chats, ConversationList.Archive), conversations.searchedLists)
        // The server answered, so the stored chats — which do match on the device — stay out of it.
        assertEquals(listOf("g9"), viewModel.state.value.targets.map { it.conversationId })
        assertEquals("jane", viewModel.state.value.query)
    }

    @Test
    fun aTermFindsTheArchivedChatsAndSaysWhereTheyLive() = runTest(dispatcher) {
        conversations.archivedSearchResult = AppResult.Success(SearchPage(items = listOf(directChat("a1", username = "jane"))))
        val (viewModel, _) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(ForwardAction.QueryChanged("jane"))
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf("a1"), state.targets.map { it.conversationId })
        assertTrue(state.targets.single().isArchived)
        assertFalse(state.isSearchFailed)
    }

    @Test
    fun offlineTheStoredPagesAnswerTheTerm() = runTest(dispatcher) {
        connectivity.isOnline.value = false
        conversations.searchResult = AppResult.Failure(ConversationError.Network)
        val (viewModel, effects) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(ForwardAction.QueryChanged("team"))
        advanceUntilIdle()

        // A network failure is the signal to fall back, not something to report (R-PAGE-8).
        assertTrue(effects.isEmpty())
        val state = viewModel.state.value
        assertEquals(listOf("g1"), state.targets.map { it.conversationId })
        assertTrue(state.isOffline)
        assertFalse(state.isSearchFailed)
    }

    @Test
    fun aTermTheServerCouldNotAnswerOffersTheRetryInsteadOfAnEmptyResult() = runTest(dispatcher) {
        conversations.searchResult = AppResult.Failure(ConversationError.Unknown)
        val (viewModel, effects) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(ForwardAction.QueryChanged("jane"))
        advanceUntilIdle()

        val state = viewModel.state.value
        assertTrue(state.targets.isEmpty())
        assertTrue(state.isSearchFailed)
        assertEquals(LoadMoreStatus.Failed, state.loadMoreStatus)
        // One question, one answer: the Archive's refusal of the same term is not reported twice.
        assertEquals(listOf(ForwardEffect.ShowListError(ConversationError.Unknown)), effects)
    }

    @Test
    fun tappingAChatForwardsTheMessageAndNamesItInTheConfirmation() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(ForwardAction.SelectTarget("g1", "Team"))
        advanceUntilIdle()

        assertEquals(listOf(source.id to ConversationId("g1")), messages.forwarded)
        // The confirmation names the chat and carries it, so the toast can offer the way there.
        assertEquals(listOf(ForwardEffect.Forwarded("g1", "Team")), effects)
        // The row is released as the sheet closes: a row left spinning would take every later tap
        // with it if the sheet ever stayed.
        assertNull(viewModel.state.value.forwardingTargetId)
    }

    @Test
    fun nativeMlsForwardUsesTheRepositoryNotAPlaintextResendDraft() = runTest(dispatcher) {
        messages.mlsConversations += setOf(FixturesSourceConversation, "g1")
        messages.requiresSealedSend = true
        val (viewModel, effects) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(ForwardAction.SelectTarget("g1", "Team"))
        advanceUntilIdle()

        assertEquals(listOf(source.id to ConversationId("g1")), messages.forwarded)
        assertTrue(messages.sent.isEmpty())
        assertTrue(mediaFiles.downloads.isEmpty())
        assertEquals(listOf(ForwardEffect.Forwarded("g1", "Team")), effects)
    }

    @Test
    fun aRefusedNativeMlsMediaForwardNeverDownloadsOrResendsThroughTheLegacyDraftPath() = runTest(dispatcher) {
        messages.mlsConversations += setOf(FixturesSourceConversation, "g1")
        messages.actionResult = AppResult.Failure(MessageError.ActionNotAllowed)
        val photo = storedPhotoMessage()
        val (viewModel, effects) = createViewModel(source = photo)
        advanceUntilIdle()

        viewModel.onAction(ForwardAction.SelectTarget("g1", "Team"))
        advanceUntilIdle()

        assertEquals(listOf(photo.id to ConversationId("g1")), messages.forwarded)
        assertTrue(mediaFiles.downloads.isEmpty())
        assertTrue(messages.sent.isEmpty())
        assertEquals(listOf(ForwardEffect.ShowMessageError(MessageError.ActionNotAllowed)), effects)
    }

    @Test
    fun nativeMlsMediaForwardOpensAnAuthenticatedFileAndQueuesANewSend() = runTest(dispatcher) {
        messages.mlsConversations += setOf(FixturesSourceConversation, "g1")
        val original = storedPhotoMessage(caption = "Private photo")
        val image = (original.content as MessageContent.Image).image
        val path = "mls/11111111-1111-1111-1111-111111111111/" +
            "22222222-2222-2222-2222-222222222222/33333333-3333-3333-3333-333333333333/0.bin"
        val source = original.copy(content = MessageContent.Image(image.copy(source = MediaSource.Remote(
            path = path,
            key = cryptoPlatform.newFileKey(64 * 1024),
            sizeBytes = image.sizeBytes,
            fileExtension = "jpg",
        )), "Private photo"))
        val (viewModel, effects) = createViewModel(source = source)
        advanceUntilIdle()

        viewModel.onAction(ForwardAction.SelectTarget("g1", "Team"))
        advanceUntilIdle()

        assertEquals(listOf(path), mediaFiles.downloads)
        assertEquals(listOf("0.jpg"), mediaFiles.downloadNames,
            "The sealed extension, not Storage's opaque .bin, names the playable copy")
        assertEquals(listOf(source.id to ConversationId("g1")), messages.forwarded)
        val draft = messages.sent.single() as MessageDraft.Images
        assertEquals("Private photo", draft.caption)
        assertEquals("0.jpg", draft.files.single().name)
        assertEquals(listOf(ForwardEffect.Forwarded("g1", "Team")), effects)
    }

    @Test
    fun mixedAndUnavailableMlsRoutesRefuseBeforeDownloadingOrResending() = runTest(dispatcher) {
        messages.mlsConversations += FixturesSourceConversation
        val photo = storedPhotoMessage()
        val (viewModel, effects) = createViewModel(source = photo)
        advanceUntilIdle()

        viewModel.onAction(ForwardAction.SelectTarget("g1", "Team"))
        advanceUntilIdle()
        assertEquals(listOf(ForwardEffect.ShowMessageError(MessageError.ActionNotAllowed)), effects)
        assertTrue(mediaFiles.downloads.isEmpty())
        assertTrue(messages.forwarded.isEmpty())
        assertTrue(messages.sent.isEmpty())

        messages.mlsConversations.clear()
        messages.mlsConversations += "g1"
        viewModel.onAction(ForwardAction.SelectTarget("g1", "Team"))
        advanceUntilIdle()
        assertEquals(ForwardEffect.ShowMessageError(MessageError.ActionNotAllowed), effects.last())
        assertTrue(messages.sent.isEmpty())

        messages.mlsConversations.clear()
        messages.unavailableMlsConversations += "g1"
        viewModel.onAction(ForwardAction.SelectTarget("g1", "Team"))
        advanceUntilIdle()
        assertEquals(ForwardEffect.ShowMessageError(MessageError.EncryptionFailed), effects.last())
        assertTrue(mediaFiles.downloads.isEmpty())
        assertTrue(messages.forwarded.isEmpty())
        assertTrue(messages.sent.isEmpty())
    }

    @Test
    fun aMessageWithAFileIsForwardedAsACopyOfItsOwn() = runTest(dispatcher) {
        val photo = storedPhotoMessage(caption = "Look")
        val (viewModel, effects) = createViewModel(source = photo)
        advanceUntilIdle()

        viewModel.onAction(ForwardAction.SelectTarget("g1", "Team"))
        advanceUntilIdle()

        // The server copies rows that carry no file; a file is downloaded and sent again, so the
        // target conversation holds a copy in its own folder (ADR 0005 §8).
        assertTrue(messages.forwarded.isEmpty())
        assertEquals(listOf("${FixturesSourceConversation}/peer/client-${photo.id.value}/0.jpg"), mediaFiles.downloads)
        val draft = messages.sent.single() as MessageDraft.Images
        assertEquals("Look", draft.caption)
        assertEquals(1, draft.files.size)
        assertEquals(listOf(ForwardEffect.Forwarded("g1", "Team")), effects)
    }

    @Test
    fun aFileThatCannotBeReadFailsTheForwardInsteadOfSendingNothing() = runTest(dispatcher) {
        mediaFiles.downloadResult = AppResult.Failure(MediaError.NotFound)
        val (viewModel, effects) = createViewModel(source = storedPhotoMessage())
        advanceUntilIdle()

        viewModel.onAction(ForwardAction.SelectTarget("g1", "Team"))
        advanceUntilIdle()

        assertEquals(listOf(ForwardEffect.ShowMessageError(MessageError.FileUnreadable)), effects)
        assertTrue(messages.sent.isEmpty())
        assertTrue(messages.forwarded.isEmpty())
    }

    @Test
    fun aMessageTheDeviceDoesNotHoldIsNotFound() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()
        advanceUntilIdle()
        messages.stored.clear()

        viewModel.onAction(ForwardAction.SelectTarget("g1", "Team"))
        advanceUntilIdle()

        assertEquals(listOf(ForwardEffect.ShowMessageError(MessageError.MessageNotFound)), effects)
        assertTrue(messages.forwarded.isEmpty())
    }

    @Test
    fun aSecondTapWhileAForwardIsRunningIsIgnored() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        messages.forwardGate = gate
        val (viewModel, effects) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(ForwardAction.SelectTarget("c1", "Jane Doe"))
        viewModel.onAction(ForwardAction.SelectTarget("g1", "Team"))
        advanceUntilIdle()
        assertEquals("c1", viewModel.state.value.forwardingTargetId)
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(source.id to ConversationId("c1")), messages.forwarded)
        assertEquals(listOf(ForwardEffect.Forwarded("c1", "Jane Doe")), effects)
    }

    @Test
    fun aRefusedForwardIsReportedAndReleasesTheRow() = runTest(dispatcher) {
        messages.actionResult = AppResult.Failure(MessageError.Blocked)
        val (viewModel, effects) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(ForwardAction.SelectTarget("c1", "Jane Doe"))
        advanceUntilIdle()

        assertEquals(listOf(ForwardEffect.ShowMessageError(MessageError.Blocked)), effects)
        assertNull(viewModel.state.value.forwardingTargetId)
        assertFalse(viewModel.state.value.isForwarding)

        // The row is released, so the user can pick another chat — or the same one again.
        viewModel.onAction(ForwardAction.SelectTarget("g1", "Team"))
        advanceUntilIdle()
        assertEquals(2, messages.forwarded.size)
    }

    @Test
    fun moreContinuesThePagerWithoutATermAndTheMatchesWithOne() = runTest(dispatcher) {
        val cursor = ConversationCursor(lastActivityAt = FixturesNow, id = ConversationId("g1"))
        conversations.searchResult = AppResult.Success(
            SearchPage(items = listOf(groupChat("g9")), nextCursor = cursor, hasMore = true),
        )
        val (viewModel, _) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(ForwardAction.LoadMore)
        advanceUntilIdle()
        assertEquals(listOf(ConversationList.Chats), conversations.loadedLists)
        assertTrue(conversations.searches.isEmpty())

        viewModel.onAction(ForwardAction.QueryChanged("jane"))
        advanceUntilIdle()
        assertTrue(viewModel.state.value.canLoadMore)

        viewModel.onAction(ForwardAction.LoadMore)
        advanceUntilIdle()
        // The next page of matches is the search's question, asked with the cursor it answered with,
        // and the chats' page comes before the archived ones'.
        assertEquals(listOf("jane", "jane", "jane"), conversations.searches)
        assertEquals(listOf(ConversationList.Chats), conversations.loadedLists)
        assertEquals(2, viewModel.state.value.targets.size)
    }

    @Test
    fun aMessageThatCannotBeForwardedIsRefusedBeforeTheServerIsAsked() = runTest(dispatcher) {
        val tombstone = source.copy(content = MessageContent.Deleted)
        val (viewModel, effects) = createViewModel(source = tombstone)
        advanceUntilIdle()

        viewModel.onAction(ForwardAction.SelectTarget("g1", "Team"))
        advanceUntilIdle()

        // The policy is checked against what the device holds, so a tombstone never reaches the RPC.
        assertEquals(listOf(ForwardEffect.ShowMessageError(MessageError.ActionNotAllowed)), effects)
        assertTrue(messages.forwarded.isEmpty())
        assertTrue(messages.sent.isEmpty())
    }
}
