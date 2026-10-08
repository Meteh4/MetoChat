package com.metoly.metochat.core.domain.conversation.repository

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.user.UserId
import kotlinx.coroutines.flow.Flow

/** Conversations the signed-in user participates in. */
public interface ConversationRepository {

    /** Direct conversations, most recent first; live-updated while collected. */
    public fun observeConversations(): Flow<AppResult<List<ConversationPreview>, ConversationError>>

    /** Returns the direct conversation with [friendId], creating it when it does not exist yet. */
    public suspend fun createDirectConversation(friendId: UserId): AppResult<ConversationId, ConversationError>
}
