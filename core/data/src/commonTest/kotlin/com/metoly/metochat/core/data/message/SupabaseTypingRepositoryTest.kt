@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.message.TypingRemoteDataSource
import com.metoly.metochat.core.network.message.dto.TypingEventDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class SupabaseTypingRepositoryTest {

    private class FakeTypingRemote : TypingRemoteDataSource {
        val events = MutableSharedFlow<TypingEventDto>()
        val sent = mutableListOf<TypingEventDto>()

        override fun typingEvents(conversationId: String): Flow<TypingEventDto> = events

        override suspend fun sendTypingEvent(conversationId: String, event: TypingEventDto) {
            sent += event
        }
    }

    private val remote = FakeTypingRemote()
    private val repository = SupabaseTypingRepository(remote, FakeSessionRepository("me"), expiry = 6.seconds)
    private val conversationId = ConversationId("conversation")

    @Test
    fun typingPeerExpiresWithoutFurtherSignals() = runTest {
        val states = mutableListOf<Set<UserId>>()
        backgroundScope.launch { repository.observeTypingUserIds(conversationId).collect { states += it } }
        runCurrent()

        remote.events.emit(TypingEventDto(userId = "peer", isTyping = true))
        runCurrent()
        assertEquals(setOf(UserId("peer")), states.last())

        advanceTimeBy(4.seconds)
        remote.events.emit(TypingEventDto(userId = "peer", isTyping = true)) // Heartbeat restarts the timer.
        advanceTimeBy(4.seconds)
        assertEquals(setOf(UserId("peer")), states.last())

        advanceTimeBy(3.seconds)
        assertEquals(emptySet(), states.last())
    }

    @Test
    fun stoppedSignalAndOwnEventsAreHandled() = runTest {
        val states = mutableListOf<Set<UserId>>()
        backgroundScope.launch { repository.observeTypingUserIds(conversationId).collect { states += it } }
        runCurrent()

        remote.events.emit(TypingEventDto(userId = "me", isTyping = true))
        remote.events.emit(TypingEventDto(userId = "peer", isTyping = true))
        remote.events.emit(TypingEventDto(userId = "peer", isTyping = false))
        runCurrent()

        assertEquals(listOf(emptySet(), setOf(UserId("peer")), emptySet()), states)
    }

    @Test
    fun setTypingSendsTheSignedInUser() = runTest {
        repository.setTyping(conversationId, isTyping = true)
        repository.setTyping(conversationId, isTyping = false)

        assertEquals(
            listOf(
                TypingEventDto(userId = "me", isTyping = true),
                TypingEventDto(userId = "me", isTyping = false),
            ),
            remote.sent,
        )
    }
}
