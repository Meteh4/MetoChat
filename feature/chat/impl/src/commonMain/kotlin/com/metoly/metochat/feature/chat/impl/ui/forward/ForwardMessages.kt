@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.forward

import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_error_blocked
import com.metoly.metochat.feature.chat.impl.resources.chat_error_network
import com.metoly.metochat.feature.chat.impl.resources.chat_error_session_expired
import com.metoly.metochat.feature.chat.impl.resources.chat_error_unknown
import com.metoly.metochat.feature.chat.impl.resources.chat_forward_success
import com.metoly.metochat.feature.chat.impl.ui.messageErrorText
import org.jetbrains.compose.resources.getString

/**
 * What the picker says about an effect (R-LANG-3): the confirmation names the chat the message
 * reached, and a refusal is worded by the same mappers the chat screen uses.
 */
internal suspend fun ForwardEffect.message(): String = when (this) {
    is ForwardEffect.Forwarded -> getString(Res.string.chat_forward_success, targetTitle)
    is ForwardEffect.ShowMessageError -> messageErrorText(error)
    is ForwardEffect.ShowListError -> error.message()
}

/** The picker only reads the chat list, so what it can report is why it could not. */
private suspend fun ConversationError.message(): String = getString(
    when (this) {
        ConversationError.SessionExpired -> Res.string.chat_error_session_expired
        ConversationError.Network -> Res.string.chat_error_network
        ConversationError.Blocked -> Res.string.chat_error_blocked
        ConversationError.NotFriends, ConversationError.Unknown -> Res.string.chat_error_unknown
    },
)
