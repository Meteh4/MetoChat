@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.repository

import com.metoly.metochat.core.model.conversation.ConversationId

/** Local-only legacy E2EE route for UI search and link-preview policy. No peer key, manual
 * verification, pin replacement or send authorization is exposed through this interface. */
public interface E2eeDeviceKeys {
    /** A pinned peer key or pending encrypted designation keeps content off plaintext endpoints. */
    public suspend fun isEndToEnd(conversationId: ConversationId): Boolean
}
