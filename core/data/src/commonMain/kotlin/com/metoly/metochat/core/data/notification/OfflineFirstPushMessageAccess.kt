@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.domain.message.usecase.DecryptMessageUseCase
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageId
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Reads a pushed message the way the chat does — Room first, then the ordinary pager, then the
 * ordinary decryption use case (ADR 0050). No new SQL, no new RPC and no new crypto: all three
 * already exist, and reusing them is what makes a notification exactly as trustworthy as a bubble.
 */
internal class OfflineFirstPushMessageAccess(
    private val messages: MessageRepository,
    private val decrypt: DecryptMessageUseCase,
) : PushMessageAccess {

    private val log = Logger.withTag("PushMessageAccess")

    override suspend fun stored(messageId: MessageId): Message? = messages.storedMessage(messageId)

    override suspend fun sync(conversationId: ConversationId, messageId: MessageId): Message? {
        // observeMessages() refreshes the newest page on subscription and writes it in one
        // transaction (R-OFF-1). Waiting for one emission that contains the pushed id is enough;
        // firstOrNull cancels the subscription, so a push never leaves a live Realtime channel or
        // a pager watcher behind. A flow that completes without a match returns null, not an
        // exception, and withTimeoutOrNull only ever cancels its own wait.
        withTimeoutOrNull(SYNC_TIMEOUT) {
            messages.observeMessages(conversationId).firstOrNull { result ->
                result is AppResult.Success && result.data.messages.any { it.id == messageId }
            }
        } ?: return null
        return messages.storedMessage(messageId)
    }

    override suspend fun open(messageId: MessageId): MessageContent? = when (val result = decrypt(messageId)) {
        is AppResult.Success -> result.data
        is AppResult.Failure -> {
            // Only the typed error is logged: never the ciphertext and never the plaintext.
            log.i { "A pushed sealed message could not be opened (${result.error}); the generic wording stays." }
            null
        }
    }

    private companion object {
        /** A push has seconds, not minutes: after this the generic wording is shown. */
        val SYNC_TIMEOUT = 3.seconds
    }
}
