@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.message.MessageLinks
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.LinkPreview
import com.metoly.metochat.core.model.message.MessageError

/**
 * Asks the server's `unfurl-link` Edge Function for the Open Graph card of [url] (ADR 0045).
 *
 * Non-public, non-HTTP(S), or malformed URLs are short-circuited locally to `Success(null)` without
 * making a network call. The repository only sends URLs for known plaintext direct chats; any
 * group, encrypted/unknown chat or missing conversation ID is suppressed. HTML is never fetched
 * on the client.
 */
public class UnfurlLinkUseCase(
    private val repository: MessageRepository,
) {
    public suspend operator fun invoke(
        url: String,
        conversationId: ConversationId? = null,
    ): AppResult<LinkPreview?, MessageError> {
        val candidate = url.trim().takeIf { MessageLinks.isPreviewablePublicWebUrl(it) }
            ?: return AppResult.Success(null)
        return repository.unfurlLink(candidate, conversationId)
    }
}
