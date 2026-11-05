@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.withOpenedContent
import kotlin.time.Instant

/**
 * One page of the messages the user starred, newest first.
 *
 * A starred message of an end-to-end encrypted conversation is a ciphertext on this device too, so
 * it is opened here ([decryptMessage]) — the list shows the message the way the chat does, not a
 * row this screen cannot read. A row that cannot be opened stays sealed, and the list says so
 * instead of pretending the message is empty.
 */
public class LoadStarredMessagesUseCase(
    private val repository: MessageRepository,
    private val decryptMessage: DecryptMessageUseCase,
) {
    public suspend operator fun invoke(before: Instant?): AppResult<List<Message>, MessageError> =
        when (val page = repository.loadStarredMessages(before)) {
            is AppResult.Failure -> page
            is AppResult.Success -> AppResult.Success(page.data.map { message -> opened(message) })
        }

    private suspend fun opened(message: Message): Message {
        if (message.content !is MessageContent.Encrypted) return message
        return when (val result = decryptMessage.openWithReply(message.id)) {
            is AppResult.Success -> message.withOpenedContent(result.data)
            is AppResult.Failure -> message
        }
    }
}
