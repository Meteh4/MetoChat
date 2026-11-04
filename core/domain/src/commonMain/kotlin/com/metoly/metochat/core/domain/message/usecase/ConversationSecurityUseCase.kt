@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.domain.message.repository.E2eeDeviceKeys
import com.metoly.metochat.core.model.conversation.ConversationId

/** Local E2EE route for search and link-preview policy. A legacy pin or pending encrypted chat
 * must never cause a server-side plaintext search; this does not authorize sending. */
public class ConversationSecurityUseCase(private val keys: E2eeDeviceKeys) {

    public suspend fun isEndToEnd(conversationId: ConversationId): Boolean =
        keys.isEndToEnd(conversationId)
}
