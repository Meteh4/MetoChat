@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.notification.repository

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.notification.InAppNotification
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * The notifications the app shows itself while it is on screen (ADR 0013). They are announced from
 * the same realtime signals the chat list follows, so they arrive within a moment of the message,
 * and they follow the same rules the server applies to pushes: no message of the user, nothing
 * silenced, nothing switched off, nothing for the conversation being read.
 *
 * Desktop has no OS push channel, so this is how a desktop user hears about a message: as the
 * in-app banner while the window is focused, as a native OS notification while it is not
 * (ADR 0042). Both read the same announcement, so the two can never disagree.
 */
public interface InAppNotificationCenter {

    /** One announcement per message of somebody else, while collected. */
    public fun observeNotifications(): Flow<InAppNotification>

    /** Reports the conversation on screen (or `null`), so its own messages are not announced. */
    public fun setActiveConversation(conversationId: ConversationId?)

    /**
     * The conversation on screen, as last reported by [setActiveConversation]. The platform shells
     * follow it: an OS notification of that conversation is dismissed when the user opens it, and a
     * push for it that arrives meanwhile is not shown (ADR 0023).
     */
    public val activeConversation: StateFlow<ConversationId?>
}
