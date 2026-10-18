@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.notification.usecase

import com.metoly.metochat.core.domain.notification.repository.InAppNotificationCenter
import com.metoly.metochat.core.model.conversation.ConversationId

/**
 * Reports which conversation is on screen: the user is already reading it, so its own messages are
 * not announced.
 */
public class SetActiveConversationUseCase(private val center: InAppNotificationCenter) {
    public operator fun invoke(conversationId: ConversationId?): Unit = center.setActiveConversation(conversationId)
}
