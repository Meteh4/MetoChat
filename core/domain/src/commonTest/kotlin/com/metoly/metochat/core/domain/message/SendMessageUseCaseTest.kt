@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.domain.message.usecase.SendMessageUseCase
import com.metoly.metochat.core.domain.validation.MessageValidator
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.LinkPreview
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageCursor
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.ReplyPreview
import com.metoly.metochat.core.model.paging.SearchPage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

class SendMessageUseCaseTest {

    @Suppress("unused")
    private class RecordingMessageRepository : MessageRepository {
        val sent = mutableListOf<MessageDraft>()
        var acceptsQueue = true

        override fun observeMessages(conversationId: ConversationId): Flow<AppResult<MessageTimeline, MessageError>> = emptyFlow()

        override suspend fun loadOlderMessages(conversationId: ConversationId): EmptyResult<MessageError> = AppResult.Success(Unit)

        override fun sendMessage(conversationId: ConversationId, draft: MessageDraft, replyTo: ReplyPreview?): Boolean {
            if (!acceptsQueue) return false
            sent += draft
            return true
        }

        override fun retryMessage(conversationId: ConversationId, clientId: ClientMessageId) = Unit

        override fun discardMessage(conversationId: ConversationId, clientId: ClientMessageId) = Unit

        override suspend fun editMessage(messageId: MessageId, text: String?): EmptyResult<MessageError> =
            AppResult.Success(Unit)

        override suspend fun deleteMessageForEveryone(messageId: MessageId): EmptyResult<MessageError> =
            AppResult.Success(Unit)

        override suspend fun deleteMessagesForMe(messageIds: List<MessageId>): EmptyResult<MessageError> =
            AppResult.Success(Unit)

        override suspend fun setReaction(messageId: MessageId, emoji: String?): EmptyResult<MessageError> =
            AppResult.Success(Unit)

        override suspend fun setStarred(messageId: MessageId, starred: Boolean): EmptyResult<MessageError> =
            AppResult.Success(Unit)

        override suspend fun voteOnPoll(
            conversationId: ConversationId,
            messageId: MessageId,
            optionIds: List<String>,
        ): EmptyResult<MessageError> = AppResult.Success(Unit)

        override suspend fun storedMessage(messageId: MessageId): Message? = null

        override suspend fun forwardMessage(
            sourceMessageId: MessageId,
            targetConversationId: ConversationId,
        ): EmptyResult<MessageError> = AppResult.Success(Unit)

        override suspend fun loadStarredMessages(before: MessageCursor?): AppResult<List<Message>, MessageError> =
            AppResult.Success(emptyList())

        override suspend fun searchMessages(
            conversationId: ConversationId,
            query: String,
            after: MessageCursor?,
        ): AppResult<SearchPage<Message, MessageCursor>, MessageError> =
            AppResult.Success(SearchPage(items = emptyList()))

        override suspend fun unfurlLink(
            url: String,
            conversationId: ConversationId?,
        ): AppResult<LinkPreview?, MessageError> = AppResult.Success(null)
    }

    private val repository = RecordingMessageRepository()
    private val sendMessage = SendMessageUseCase(repository)
    private val conversationId = ConversationId("conversation")

    @Test
    fun textIsTrimmedBeforeSending() {
        assertEquals(AppResult.Success(Unit), sendMessage(conversationId, "  Hello \n"))
        assertEquals(listOf<MessageDraft>(MessageDraft.Text("Hello")), repository.sent)
    }

    @Test
    fun ownerChangeBeforeQueueIsNotReportedAsAQueuedSend() {
        repository.acceptsQueue = false
        assertEquals(AppResult.Failure(MessageError.SessionExpired), sendMessage(conversationId, "Keep this draft"))
        assertTrue(repository.sent.isEmpty())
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

    @Test
    fun blankCaptionIsDroppedBeforeSending() {
        val photo = LocalFile(uri = "photo.jpg", name = "photo.jpg", sizeBytes = 100, mimeType = "image/jpeg")

        assertEquals(AppResult.Success(Unit), sendMessage(conversationId, MessageDraft.Images(listOf(photo), caption = "  ")))
        assertEquals(listOf<MessageDraft>(MessageDraft.Images(listOf(photo), caption = null)), repository.sent)
    }

    @Test
    fun invalidDraftIsNotSent() {
        val result = sendMessage(conversationId, MessageDraft.Location(GeoPoint(latitude = 91.0, longitude = 0.0)))

        assertEquals(AppResult.Failure(MessageError.InvalidLocation), result)
        assertTrue(repository.sent.isEmpty())
    }
}
