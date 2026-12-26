@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.conversation.usecase

import com.metoly.metochat.core.domain.conversation.repository.ConversationRepository
import kotlinx.coroutines.flow.Flow

/**
 * Unread messages waiting in the Archive, live from the device copy (ADR 0033). The Chats tab
 * wears it on the Archive pill: a chat put away keeps its notifications, and the count is how the
 * user still sees that something arrived there.
 */
public class ObserveArchivedUnreadCountUseCase(private val repository: ConversationRepository) {
    public operator fun invoke(): Flow<Int> = repository.observeArchivedUnreadCount()
}
