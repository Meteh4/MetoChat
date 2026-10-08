package com.metoly.metochat.core.data.conversation

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.common.liveQuery
import com.metoly.metochat.core.data.common.signedInUserId
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.conversation.repository.ConversationRepository
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.conversation.ConversationRemoteDataSource
import kotlinx.coroutines.flow.Flow

internal class SupabaseConversationRepository(
    private val remote: ConversationRemoteDataSource,
    private val sessionRepository: SessionRepository,
) : ConversationRepository {

    private val log = Logger.withTag("ConversationRepository")

    override fun observeConversations(): Flow<AppResult<List<ConversationPreview>, ConversationError>> = liveQuery(
        signedInUserId = sessionRepository.signedInUserId(),
        changes = { userId -> remote.conversationChanges(userId) },
        mapError = Throwable::toConversationError,
    ) {
        remote.fetchMyConversations().map { it.toDomain() }
    }

    override fun observeConversation(id: ConversationId): Flow<AppResult<ConversationPreview?, ConversationError>> =
        liveQuery(
            signedInUserId = sessionRepository.signedInUserId(),
            changes = { userId -> remote.conversationChanges(userId, conversationId = id.value) },
            mapError = Throwable::toConversationError,
        ) {
            remote.fetchConversation(id.value)?.toDomain()
        }

    override suspend fun createDirectConversation(friendId: UserId): AppResult<ConversationId, ConversationError> =
        suspendRunCatching { remote.createDirectConversation(friendId.value) }.fold(
            onSuccess = { AppResult.Success(ConversationId(it)) },
            onFailure = { error ->
                log.w(error) { "Creating a direct conversation failed" }
                AppResult.Failure(error.toConversationError())
            },
        )

    override suspend fun markAsRead(conversationId: ConversationId, lastMessageId: MessageId): EmptyResult<ConversationError> =
        suspendRunCatching { remote.markAsRead(conversationId.value, lastMessageId.value) }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { error ->
                log.w(error) { "Marking a conversation as read failed" }
                AppResult.Failure(error.toConversationError())
            },
        )
}
