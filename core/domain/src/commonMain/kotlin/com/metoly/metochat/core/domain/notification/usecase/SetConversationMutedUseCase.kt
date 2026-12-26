@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.notification.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.notification.repository.NotificationRepository
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import kotlin.time.Instant

/** Silences a conversation until [mutedUntil], or switches its notifications back on with `null`. */
public class SetConversationMutedUseCase(private val repository: NotificationRepository) {
    public suspend operator fun invoke(
        conversationId: ConversationId,
        mutedUntil: Instant?,
    ): EmptyResult<ConversationError> = repository.setConversationMuted(conversationId, mutedUntil)
}
