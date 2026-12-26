@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.domain.message.repository.ComposerDraftRepository
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ComposerDraft

/**
 * Keeps what was written in a conversation, so that it is still there when the chat is opened
 * again (ADR 0034). An empty draft removes the stored one instead of keeping a blank row.
 */
public class SaveComposerDraftUseCase(private val repository: ComposerDraftRepository) {

    public suspend operator fun invoke(conversationId: ConversationId, draft: ComposerDraft) {
        if (draft.isEmpty) {
            repository.clearDraft(conversationId)
        } else {
            repository.saveDraft(conversationId, draft)
        }
    }
}
