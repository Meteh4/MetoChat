@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.domain.message.repository.ComposerDraftRepository
import com.metoly.metochat.core.model.conversation.ConversationId

/** Forgets the unsent text of a conversation: it was sent, discarded, or the chat is gone (ADR 0034). */
public class ClearComposerDraftUseCase(private val repository: ComposerDraftRepository) {

    public suspend operator fun invoke(conversationId: ConversationId) {
        repository.clearDraft(conversationId)
    }
}
