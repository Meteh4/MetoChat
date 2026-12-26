@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.domain.message.toConversationMedia
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ConversationMedia
import com.metoly.metochat.core.model.message.MessageError
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * The photos and videos of a conversation for the media viewer, live-updated like the chat itself
 * (new media, deletions). It is a view of the conversation's messages, so it works offline and
 * stays consistent with the chat; older media appear as older messages are loaded
 * ([LoadOlderMessagesUseCase]).
 */
public class ObserveConversationMediaUseCase(
    private val repository: MessageRepository,
) {

    public operator fun invoke(conversationId: ConversationId): Flow<AppResult<ConversationMedia, MessageError>> =
        repository.observeMessages(conversationId)
            .map { result ->
                when (result) {
                    is AppResult.Failure -> AppResult.Failure(result.error)
                    is AppResult.Success -> AppResult.Success(result.data.toConversationMedia())
                }
            }
            // New text messages, or reactions to them, change nothing here.
            .distinctUntilChanged()
}
