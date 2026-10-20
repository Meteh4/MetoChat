@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.domain.message.repository.ComposerDraftRepository
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ComposerDraft

/** Reads the unsent text of a conversation when its screen opens (ADR 0034). */
public class ReadComposerDraftUseCase(private val repository: ComposerDraftRepository) {

    public suspend operator fun invoke(conversationId: ConversationId): ComposerDraft? =
        repository.readDraft(conversationId)
}
