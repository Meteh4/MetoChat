package com.metoly.metochat.feature.chat.impl.ui.fake

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.conversation.repository.ConversationRepository
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.domain.message.repository.TypingRepository
import com.metoly.metochat.core.domain.presence.repository.PresenceRepository
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.user.UserId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull

class FakeConversationRepository : ConversationRepository {
    val conversation = MutableStateFlow<AppResult<ConversationPreview?, ConversationError>?>(null)
    val markedAsRead = mutableListOf<MessageId>()

    override fun observeConversations(): Flow<AppResult<List<ConversationPreview>, ConversationError>> = error("Not used")

    override fun observeConversation(id: ConversationId): Flow<AppResult<ConversationPreview?, ConversationError>> =
        conversation.filterNotNull()

    override suspend fun createDirectConversation(friendId: UserId): AppResult<ConversationId, ConversationError> = error("Not used")

    override suspend fun markAsRead(conversationId: ConversationId, lastMessageId: MessageId): EmptyResult<ConversationError> {
        markedAsRead += lastMessageId
        return AppResult.Success(Unit)
    }
}

class FakeMessageRepository : MessageRepository {
    val timeline = MutableSharedFlow<AppResult<MessageTimeline, MessageError>>(replay = 1)
    val sent = mutableListOf<MessageContent>()
    val retried = mutableListOf<ClientMessageId>()
    val discarded = mutableListOf<ClientMessageId>()
    var olderResult: EmptyResult<MessageError> = AppResult.Success(Unit)
    var olderLoads = 0

    override fun observeMessages(conversationId: ConversationId): Flow<AppResult<MessageTimeline, MessageError>> = timeline

    override suspend fun loadOlderMessages(conversationId: ConversationId): EmptyResult<MessageError> {
        olderLoads++
        return olderResult
    }

    override fun sendMessage(conversationId: ConversationId, content: MessageContent) {
        sent += content
    }

    override fun retryMessage(conversationId: ConversationId, clientId: ClientMessageId) {
        retried += clientId
    }

    override fun discardMessage(conversationId: ConversationId, clientId: ClientMessageId) {
        discarded += clientId
    }
}

class FakeTypingRepository : TypingRepository {
    val typingUserIds = MutableStateFlow<Set<UserId>>(emptySet())
    val signals = mutableListOf<Boolean>()

    override fun observeTypingUserIds(conversationId: ConversationId): Flow<Set<UserId>> = typingUserIds

    override suspend fun setTyping(conversationId: ConversationId, isTyping: Boolean) {
        signals += isTyping
    }
}

class FakePresenceRepository : PresenceRepository {
    val online = MutableStateFlow<Set<UserId>>(emptySet())

    override fun observeOnlineUserIds(): Flow<Set<UserId>> = online
}
