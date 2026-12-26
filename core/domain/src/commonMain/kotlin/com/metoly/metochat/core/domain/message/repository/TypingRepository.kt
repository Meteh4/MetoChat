@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.repository

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.user.UserId
import kotlinx.coroutines.flow.Flow

/** Ephemeral "typing…" state of conversation participants. */
public interface TypingRepository {

    /**
     * Other participants of [conversationId] who are typing right now. A participant counts as
     * typing for a few seconds after their last signal, or until they stop.
     */
    public fun observeTypingUserIds(conversationId: ConversationId): Flow<Set<UserId>>

    /**
     * Tells the other participants whether the signed-in user is typing. Best effort: delivered
     * only while [observeTypingUserIds] is collected for the same conversation.
     */
    public suspend fun setTyping(conversationId: ConversationId, isTyping: Boolean)
}
