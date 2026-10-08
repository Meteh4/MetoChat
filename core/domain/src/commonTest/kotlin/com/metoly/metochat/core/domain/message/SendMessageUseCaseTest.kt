package com.metoly.metochat.core.domain.message

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.domain.message.usecase.SendMessageUseCase
import com.metoly.metochat.core.domain.validation.MessageValidator
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageTimeline
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

class SendMessageUseCaseTest {

    private class RecordingMessageRepository : MessageRepository {
        val sent = mutableListOf<MessageContent>()

        override fun observeMessages(conversationId: ConversationId): Flow<AppResult<MessageTimeline, MessageError>> = emptyFlow()

        override suspend fun loadOlderMessages(conversationId: ConversationId): EmptyResult<MessageError> = AppResult.Success(Unit)

        override fun sendMessage(conversationId: ConversationId, content: MessageContent) {
            sent += content
        }

        override fun retryMessage(conversationId: ConversationId, clientId: ClientMessageId) = Unit

        override fun discardMessage(conversationId: ConversationId, clientId: ClientMessageId) = Unit
    }

    private val repository = RecordingMessageRepository()
    private val sendMessage = SendMessageUseCase(repository)
    private val conversationId = ConversationId("conversation")

    @Test
    fun textIsTrimmedBeforeSending() {
        assertEquals(AppResult.Success(Unit), sendMessage(conversationId, "  Hello \n"))
        assertEquals(listOf<MessageContent>(MessageContent.Text("Hello")), repository.sent)
    }

    @Test
    fun blankTextIsRejected() {
        assertEquals(AppResult.Failure(MessageError.Blank), sendMessage(conversationId, " \n\t "))
        assertTrue(repository.sent.isEmpty())
    }

    @Test
    fun tooLongTextIsRejected() {
        val text = "a".repeat(MessageValidator.MAX_LENGTH + 1)

        assertEquals(AppResult.Failure(MessageError.TooLong(MessageValidator.MAX_LENGTH)), sendMessage(conversationId, text))
        assertTrue(repository.sent.isEmpty())
    }

    @Test
    fun textOfMaximumLengthIsSent() {
        assertEquals(AppResult.Success(Unit), sendMessage(conversationId, "a".repeat(MessageValidator.MAX_LENGTH)))
    }
}
