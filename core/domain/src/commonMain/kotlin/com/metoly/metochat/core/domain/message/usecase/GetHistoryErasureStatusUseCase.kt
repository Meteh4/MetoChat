@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.HistoryErasureStatus

/** A fresh native/server read; local hide alone is never proof of backup erasure. */
public class GetHistoryErasureStatusUseCase(private val repository: MessageRepository) {
    public suspend operator fun invoke(conversationId: ConversationId): HistoryErasureStatus =
        repository.historyErasureStatus(conversationId)
}
