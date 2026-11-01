@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_error_network
import com.metoly.metochat.feature.chat.impl.resources.chat_error_session_expired
import com.metoly.metochat.feature.chat.impl.resources.chat_error_unknown
import org.jetbrains.compose.resources.StringResource

/**
 * The words the chat screen and the forward picker use for a failed conversation action. Pure and
 * shared, so both surfaces say the same thing and the wording is assertable in `commonTest`.
 *
 * ADR 0029 §3: [ConversationError.Blocked] is deliberately grouped with `NotFriends` and
 * `Unknown`. A block is private; the sender must read exactly the generic failure of an
 * unexplained error, never a sentence of its own. `core:data` keeps `Blocked` in a Kermit line.
 */
internal fun ConversationError.chatErrorResource(): StringResource = when (this) {
    ConversationError.SessionExpired -> Res.string.chat_error_session_expired
    ConversationError.Network -> Res.string.chat_error_network
    ConversationError.NotFriends, ConversationError.Blocked, ConversationError.Unknown,
    ConversationError.EncryptionUnavailable, ConversationError.EncryptionSetupPending ->
        Res.string.chat_error_unknown
}
