@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageError
import kotlin.time.Instant

/** One page of the messages the user starred, newest first. */
public class LoadStarredMessagesUseCase(
    private val repository: MessageRepository,
) {
    public suspend operator fun invoke(before: Instant?): AppResult<List<Message>, MessageError> =
        repository.loadStarredMessages(before)
}
