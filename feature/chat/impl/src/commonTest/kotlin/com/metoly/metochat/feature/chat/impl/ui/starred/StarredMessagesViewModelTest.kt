@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.starred

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationsUseCase
import com.metoly.metochat.core.domain.message.usecase.DecryptMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.LoadStarredMessagesUseCase
import com.metoly.metochat.core.domain.message.usecase.SetMessageStarUseCase
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationParticipant
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.ConversationRole
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.AudioAttachment
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.DocumentAttachment
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.feature.chat.impl.ui.ChatOpenIntent
import com.metoly.metochat.feature.chat.impl.ui.ChatOpenIntents
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeConversationRepository
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeMessageRepository
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class StarredMessagesViewModelTest {

    private val cryptoPlatform = CryptoPlatform()

    private val dispatcher = StandardTestDispatcher()
    private val now = Instant.parse("2026-10-16T12:00:00Z")
    private val clock = object : Clock {
        override fun now(): Instant = now
    }
    private val conversationId = ConversationId("conv-1")
    private val peer = UserProfile(
        id = UserId("peer-1"),
        username = "alex",
        displayName = "Alex Rivera",
        avatarUrl = null,
    )

    private lateinit var messages: FakeMessageRepository
    private lateinit var conversations: FakeConversationRepository
    private lateinit var chatIntents: ChatOpenIntents

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        messages = FakeMessageRepository()
        conversations = FakeConversationRepository()
        chatIntents = ChatOpenIntents()
        conversations.conversations.value = AppResult.Success(
            PagedList(
                items = listOf(
                    ConversationPreview(
                        id = conversationId,
                        peer = peer,
                        lastActivityAt = now,
                    ),
                ),
                isLoaded = true,
            ),
        )
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(): StarredMessagesViewModel = StarredMessagesViewModel(
        loadStarredMessages = LoadStarredMessagesUseCase(
            messages,
            DecryptMessageUseCase(cryptoPlatform, messages),
        ),
        setMessageStar = SetMessageStarUseCase(messages),
        observeConversations = ObserveConversationsUseCase(conversations),
        chatIntents = chatIntents,
        clock = clock,
    )

    @Test
    fun loadsAndFiltersStarredMessagesByQueryAndKind() = runTest(dispatcher) {
        val textMessage = Message(
            id = MessageId("m-1"),
            clientId = ClientMessageId("c-1"),
            conversationId = conversationId,
            senderId = peer.id,
            content = MessageContent.Text("Meet at the harbour"),
            sentAt = Instant.parse("2026-10-16T10:00:00Z"),
            isStarred = true,
        )
        val docMessage = Message(
            id = MessageId("m-2"),
            clientId = ClientMessageId("c-2"),
            conversationId = conversationId,
            senderId = peer.id,
            content = MessageContent.Document(
                document = DocumentAttachment(
                    source = MediaSource.Remote("docs/spec.pdf"),
                    fileName = "Architecture_Spec.pdf",
                    sizeBytes = 1024L * 512L,
                ),
            ),
            sentAt = Instant.parse("2026-10-15T10:00:00Z"),
            isStarred = true,
        )
        val voiceMessage = Message(
            id = MessageId("m-3"),
            clientId = ClientMessageId("c-3"),
            conversationId = conversationId,
            senderId = peer.id,
            content = MessageContent.Audio(
                audio = AudioAttachment(
                    source = MediaSource.Remote("voice/note.m4a"),
                    durationMillis = 42_000L,
                ),
            ),
            sentAt = Instant.parse("2026-10-14T10:00:00Z"),
            isStarred = true,
        )
        messages.starredMessages = listOf(textMessage, docMessage, voiceMessage)

        val viewModel = createViewModel()
        advanceUntilIdle()

        val initial = viewModel.state.value
        assertFalse(initial.isLoading)
        assertEquals(3, initial.totalCount)
        assertEquals(3, initial.items.size)
        assertEquals("Alex Rivera", initial.items.first().conversationTitle)

        viewModel.onAction(StarredMessagesAction.FilterSelected(StarredFilter.Files))
        assertEquals(listOf("m-2"), viewModel.state.value.items.map { it.messageId })
        assertEquals(3, viewModel.state.value.totalCount)

        viewModel.onAction(StarredMessagesAction.FilterSelected(StarredFilter.Audio))
        assertEquals(listOf("m-3"), viewModel.state.value.items.map { it.messageId })
        assertEquals(3, viewModel.state.value.totalCount)

        viewModel.onAction(StarredMessagesAction.ClearFilters)
        viewModel.onAction(StarredMessagesAction.QueryChanged("harbour"))
        assertEquals(listOf("m-1"), viewModel.state.value.items.map { it.messageId })
        assertEquals(3, viewModel.state.value.totalCount)
    }

    @Test
    fun starredGroupMessagesReuseConversationDetailsWithoutChangingNames() = runTest(dispatcher) {
        val groupId = ConversationId("group-1")
        val member = UserProfile(id = UserId("member-1"), username = "member", displayName = "Group Member")
        conversations.conversations.value = AppResult.Success(
            PagedList(
                items = listOf(
                    ConversationPreview(
                        id = groupId,
                        peer = null,
                        lastActivityAt = now,
                        kind = ConversationKind.Group,
                        title = "Project Team",
                        participants = listOf(ConversationParticipant(member, ConversationRole.Member)),
                    ),
                ),
                isLoaded = true,
            ),
        )
        messages.starredMessages = listOf("m-1", "m-2").mapIndexed { index, id ->
            Message(
                id = MessageId(id),
                clientId = ClientMessageId("c-$id"),
                conversationId = groupId,
                senderId = member.id,
                content = MessageContent.Text("Note $index"),
                sentAt = now,
                isStarred = true,
            )
        }

        val viewModel = createViewModel()
        advanceUntilIdle()

        assertEquals(listOf("m-1", "m-2"), viewModel.state.value.items.map { it.messageId })
        assertTrue(viewModel.state.value.items.all { it.conversationTitle == "Project Team" })
        assertTrue(viewModel.state.value.items.all { it.senderName == "Group Member" })
    }

    @Test
    fun unstarringRemovesItemOptimisticallyAndRestoresOnFailure() = runTest(dispatcher) {
        val msg = Message(
            id = MessageId("m-1"),
            clientId = ClientMessageId("c-1"),
            conversationId = conversationId,
            senderId = peer.id,
            content = MessageContent.Text("Important note"),
            sentAt = now,
            isStarred = true,
        )
        messages.starredMessages = listOf(msg)
        val viewModel = createViewModel()
        advanceUntilIdle()
        assertEquals(1, viewModel.state.value.items.size)

        messages.actionResult = AppResult.Failure(MessageError.Network)
        viewModel.onAction(StarredMessagesAction.Unstar("m-1"))
        // Optimistically removed before the coroutine finishes.
        assertTrue(viewModel.state.value.items.isEmpty())

        advanceUntilIdle()
        // Restored because the server call failed.
        assertEquals(1, viewModel.state.value.items.size)
    }

    @Test
    fun openingAStarredMessageRegistersJumpToMessageIntent() = runTest(dispatcher) {
        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(StarredMessagesAction.OpenMessage(conversationId.value, "m-42"))
        val intent = chatIntents.observe(conversationId).first()
        val jump = assertIs<ChatOpenIntent.JumpToMessage>(intent)
        assertEquals("m-42", jump.messageId)
        assertTrue(chatIntents.consume(jump, now))
    }

    @Test
    fun loadMoreStopsWhenCursorReturnsOnlyAlreadyLoadedMessages() = runTest(dispatcher) {
        val msg = Message(
            id = MessageId("m-1"),
            clientId = ClientMessageId("c-1"),
            conversationId = conversationId,
            senderId = peer.id,
            content = MessageContent.Text("Important note"),
            sentAt = now,
            isStarred = true,
        )
        messages.starredMessages = listOf(msg)
        val viewModel = createViewModel()
        advanceUntilIdle()
        assertTrue(viewModel.state.value.canLoadMore)

        viewModel.onAction(StarredMessagesAction.LoadMore)
        advanceUntilIdle()
        assertEquals(1, viewModel.state.value.items.size)
        assertFalse(viewModel.state.value.canLoadMore)
    }
}
