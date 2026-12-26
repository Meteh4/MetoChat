@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.domain.message.repository.TypingRepository
import com.metoly.metochat.core.model.conversation.ConversationId

public class SetTypingUseCase(private val repository: TypingRepository) {
    public suspend operator fun invoke(conversationId: ConversationId, isTyping: Boolean) {
        repository.setTyping(conversationId, isTyping)
    }
}
