package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.getOrNull
import com.metoly.metochat.core.data.message.FakeMessageRemoteDataSource.Companion.CONVERSATION
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.OutgoingMessageStatus
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class SupabaseMessageRepositoryTest {

    private val conversationId = ConversationId(CONVERSATION)
    private val remote = FakeMessageRemoteDataSource()
    private val results = mutableListOf<AppResult<MessageTimeline, MessageError>>()

    private val timelines: List<MessageTimeline>
        get() = results.mapNotNull { it.getOrNull() }

    private val latest: MessageTimeline get() = timelines.last()

    private fun TestScope.repository(): SupabaseMessageRepository {
        var nextClientId = 0
        return SupabaseMessageRepository(
            remote = remote,
            sessionRepository = FakeSessionRepository(FakeMessageRemoteDataSource.ME),
            applicationScope = backgroundScope,
            clock = object : Clock {
                override fun now(): Instant = Instant.fromEpochSeconds(0)
            },
            newClientId = { "client-${++nextClientId}" },
        )
    }

    private fun TestScope.observe(repository: SupabaseMessageRepository) {
        backgroundScope.launch { repository.observeMessages(conversationId).collect { results += it } }
        runCurrent()
    }

    @Test
    fun initialLoadShowsTheNewestMessages() = runTest {
        remote.storeFromPeer("Hi")
        val repository = repository()

        observe(repository)

        assertTrue(latest.isLoaded)
        assertEquals(listOf("Hi"), latest.messages.map { (it.content as MessageContent.Text).body })
        assertFalse(latest.hasOlderMessages)
    }

    @Test
    fun sentMessageShowsAtOnceAndIsNeverDuplicated() = runTest {
        val repository = repository()
        observe(repository)
        val gate = CompletableDeferred<Unit>()
        remote.sendGate = gate

        repository.sendMessage(conversationId, MessageContent.Text("Hello"))
        runCurrent()
        assertEquals(OutgoingMessageStatus.Sending, latest.outgoing.single().status)

        gate.complete(Unit)
        runCurrent()

        assertTrue(latest.outgoing.isEmpty())
        assertEquals(listOf(ClientMessageId("client-1")), latest.messages.map { it.clientId })
        timelines.forEach { timeline ->
            val shownTwice = timeline.outgoing.map { it.clientId }.intersect(timeline.messages.map { it.clientId }.toSet())
            assertTrue(shownTwice.isEmpty(), "A message was shown twice: $shownTwice")
        }
    }

    @Test
    fun messagesAreDeliveredInTheOrderTheyWereSent() = runTest {
        val repository = repository()
        observe(repository)
        val gate = CompletableDeferred<Unit>()
        remote.sendGate = gate

        repeat(3) { index -> repository.sendMessage(conversationId, MessageContent.Text("Message $index")) }
        gate.complete(Unit)
        runCurrent()

        assertEquals(listOf("client-1", "client-2", "client-3"), remote.sentClientIds)
        assertEquals(
            listOf("Message 2", "Message 1", "Message 0"),
            latest.messages.map { (it.content as MessageContent.Text).body },
        )
    }

    @Test
    fun failedMessageCanBeRetriedWithoutDuplicates() = runTest {
        val repository = repository()
        observe(repository)
        remote.sendError = HttpRequestTimeoutException("send_message", 10_000)

        repository.sendMessage(conversationId, MessageContent.Text("Hello"))
        runCurrent()
        assertEquals(OutgoingMessageStatus.Failed(MessageError.Network), latest.outgoing.single().status)

        remote.sendError = null
        repository.retryMessage(conversationId, ClientMessageId("client-1"))
        repository.retryMessage(conversationId, ClientMessageId("client-1")) // Ignored: not failed any more.
        runCurrent()

        assertTrue(latest.outgoing.isEmpty())
        assertEquals(1, latest.messages.size)
        assertEquals(listOf("client-1"), remote.sentClientIds)
    }

    @Test
    fun failedMessageCanBeDiscarded() = runTest {
        val repository = repository()
        observe(repository)
        remote.sendError = HttpRequestTimeoutException("send_message", 10_000)
        repository.sendMessage(conversationId, MessageContent.Text("Hello"))
        runCurrent()

        repository.discardMessage(conversationId, ClientMessageId("client-1"))
        runCurrent()

        assertTrue(latest.outgoing.isEmpty())
        assertTrue(latest.messages.isEmpty())
    }

    @Test
    fun changeSignalRefreshesTheMessages() = runTest {
        val repository = repository()
        observe(repository)

        remote.storeFromPeer("New")
        remote.changes.emit(Unit)
        runCurrent()

        assertEquals(1, latest.messages.size)
    }

    @Test
    fun olderMessagesArePagedWithAKeysetCursor() = runTest {
        repeat(120) { remote.storeFromPeer("Message $it") }
        val repository = repository()
        observe(repository)
        assertEquals(SupabaseMessageRepository.PAGE_SIZE, latest.messages.size)
        assertTrue(latest.hasOlderMessages)

        assertEquals(AppResult.Success(Unit), repository.loadOlderMessages(conversationId))
        assertEquals(AppResult.Success(Unit), repository.loadOlderMessages(conversationId))
        runCurrent()

        assertEquals(120, latest.messages.size)
        assertEquals(120, latest.messages.map { it.id }.toSet().size)
        assertEquals(latest.messages.sortedWith(NewestFirst), latest.messages)
        assertFalse(latest.hasOlderMessages)
    }

    @Test
    fun failedRefreshIsReportedOnceAndRetried() = runTest {
        remote.storeFromPeer("Hi")
        remote.fetchError = HttpRequestTimeoutException("get_messages", 10_000)
        val repository = repository()

        observe(repository)
        advanceTimeBy(SupabaseMessageRepository.retryDelay(0) + 1.seconds)
        assertEquals(1, results.count { it is AppResult.Failure })
        assertFalse(latest.isLoaded)

        remote.fetchError = null
        advanceTimeBy(SupabaseMessageRepository.retryDelay(1) + 1.seconds)

        assertEquals(AppResult.Failure(MessageError.Network), results.first { it is AppResult.Failure })
        assertTrue(latest.isLoaded)
        assertEquals(1, latest.messages.size)
    }

    @Test
    fun reopenedChatShowsCachedMessagesImmediately() = runTest {
        remote.storeFromPeer("Hi")
        val repository = repository()
        val first = backgroundScope.launch { repository.observeMessages(conversationId).collect {} }
        runCurrent()
        first.cancel()
        runCurrent()

        remote.fetchError = HttpRequestTimeoutException("get_messages", 10_000)
        observe(repository)

        assertEquals(1, timelines.first().messages.size)
    }
}
