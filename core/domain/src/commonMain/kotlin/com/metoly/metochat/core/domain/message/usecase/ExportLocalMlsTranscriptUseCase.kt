@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.message.repository.LocalChatExportError
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.model.conversation.ConversationId

/** Only invoked AFTER the user confirms a readable export and chooses an OS file destination. */
public class ExportLocalMlsTranscriptUseCase(private val repository: MessageRepository) {
    public suspend operator fun invoke(
        conversationId: ConversationId,
    ): AppResult<String, LocalChatExportError> = repository.exportLocalMlsTranscript(conversationId)
}
