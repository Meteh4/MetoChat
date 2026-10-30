@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.model

import com.metoly.metochat.core.domain.message.MessageSearchText
import com.metoly.metochat.core.model.message.Message

/**
 * Device-only search over the decrypted messages a chat has already loaded (ADR 0054).
 *
 * This is not the plaintext chat's server search and not an offline fallback: it is the explicit
 * encrypted-chat path. The query never leaves the device, and the UI says the scope is the loaded
 * timeline so older history that was never fetched is not silently presented as "no matches".
 */
internal object LocalMessageSearch {

    /** Matching stored messages, newest first; a blank query has no matches. */
    fun search(messages: List<Message>, query: String): List<Message> {
        val term = MessageSearchText.normalizeQuery(query)
        if (term.isEmpty()) return emptyList()
        return messages
            .asSequence()
            .filter { MessageSearchText.matches(it, term) }
            .sortedWith(compareByDescending<Message> { it.sentAt }.thenByDescending { it.id.value })
            .toList()
    }
}
