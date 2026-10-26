@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.domain.message.toConversationMedia
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ConversationMedia
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageTimeline
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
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

    /**
     * Plaintext of the messages opened so far, by message id and ciphertext: the timeline emits on
     * every reaction and read cursor, and opening an unchanged message again is pure cost. Keying
     * on the ciphertext is what keeps an *edited* message from showing its previous picture.
     */
    private val opened = mutableMapOf<String, Pair<String, MessageContent>>()

    public operator fun invoke(conversationId: ConversationId): Flow<AppResult<ConversationMedia, MessageError>> =
        repository.observeMessages(conversationId)
            .transform { result ->
                when (result) {
                    is AppResult.Failure -> emit(AppResult.Failure(result.error))
                    is AppResult.Success -> emit(AppResult.Success(result.data.decrypted().toConversationMedia()))
                }
            }
            // New text messages, or reactions to them, change nothing here.
            .distinctUntilChanged()

    /** The timeline with every sealed row this device can open replaced by its plaintext. */
    private suspend fun MessageTimeline.decrypted(): MessageTimeline {
        var changed = false
        val messages = messages.map { message ->
            val content = message.content
            if (content !is MessageContent.Encrypted) return@map message
            val cached = opened[message.id.value]
            if (cached != null && cached.first == content.ciphertext) return@map message.copy(content = cached.second)
            when (val result = decryptMessage(message.id)) {
                is AppResult.Success -> {
                    changed = true
                    opened[message.id.value] = content.ciphertext to result.data
                    message.copy(content = result.data)
                }
                // Left sealed: the mapper has no use for it, and it is retried when it changes.
                is AppResult.Failure -> {
                    if (cached != null) opened.remove(message.id.value)
                    message
                }
            }
        }
        return if (changed) copy(messages = messages) else this
    }
}
