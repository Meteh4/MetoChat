@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.domain.message.repository.MessageRepository
import kotlinx.coroutines.flow.Flow

/** Streams the current user's recently used reaction emojis, most recent first. */
public class ObserveRecentReactionsUseCase(
    private val repository: MessageRepository,
) {
    public operator fun invoke(): Flow<List<String>> = repository.observeRecentReactions()
}
