@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.domain.message.toConversationMedia
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ConversationMedia
import com.metoly.metochat.core.model.message.MessageError
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transform

/**
 * The photos and videos of a conversation for the media viewer, live-updated like the chat itself
 * (new media, deletions). It is a view of the conversation's messages, so it works offline and
 * stays consistent with the chat; older media appear as older messages are loaded
 * ([LoadOlderMessagesUseCase]).
 *
 * A message of an end-to-end encrypted conversation is stored as ciphertext, and ciphertext has no
 * photo in it: the rows are opened here ([decryptMessage]) for the same reason the chat opens them,
 * so the gallery and the viewer see the same files the bubbles show. A row that cannot be opened
 * (another device's key, a damaged payload) is left sealed and simply does not appear — nothing is
 * shown that the device cannot actually read.
 */
public class ObserveConversationMediaUseCase(
    private val repository: MessageRepository,
    private val decryptMessage: DecryptMessageUseCase,
) {

    public operator fun invoke(conversationId: ConversationId): Flow<AppResult<ConversationMedia, MessageError>> {
        // Gallery caches are per conversation and must recheck a pin or identity after a change.
        val opener = SealedTimelineOpener(
            decryptMessage = { messageId -> decryptMessage.openWithReply(messageId) },
            currentKeyState = { decryptMessage.openingKeyState(conversationId) },
        )
        return repository.observeMessages(conversationId)
            .transform { result ->
                when (result) {
                    is AppResult.Failure -> emit(AppResult.Failure(result.error))
                    is AppResult.Success -> emit(AppResult.Success(opener.open(result.data).toConversationMedia()))
                }
            }
            // New text messages, or reactions to them, change nothing here.
            .distinctUntilChanged()
    }
}
