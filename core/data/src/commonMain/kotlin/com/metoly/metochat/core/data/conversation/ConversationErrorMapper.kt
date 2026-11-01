@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.conversation

import com.metoly.metochat.core.data.common.BlockedAction
import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.logBlockedRefusal
import com.metoly.metochat.core.data.common.toRemoteFailure
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.network.LegacyContentDisabledException

/**
 * The boundary every real failure passes through. ADR 0029 §3: the block reason is recorded here,
 * once, in a Kermit line — never handed to a UI surface as a distinguishable sentence.
 */
internal fun Throwable.toConversationError(): ConversationError = when (this) {
    is LegacyContentDisabledException -> ConversationError.EncryptionUnavailable
    else -> toRemoteFailure().toConversationError().also { error ->
        if (error == ConversationError.Blocked) logBlockedRefusal(BlockedAction.Conversation)
    }
}

/**
 * A pure `when` over the sealed [RemoteFailure]: no side effects, so tests can assert the typed
 * reason directly. The diagnostic log belongs to `Throwable.toConversationError()`, not here.
 */
internal fun RemoteFailure.toConversationError(): ConversationError = when (this) {
    is RemoteFailure.Domain -> when (code) {
        RemoteErrorCodes.NOT_FRIENDS, RemoteErrorCodes.CANNOT_ADD_SELF -> ConversationError.NotFriends
        RemoteErrorCodes.USER_BLOCKED -> ConversationError.Blocked
        else -> ConversationError.Unknown
    }
    RemoteFailure.SessionExpired -> ConversationError.SessionExpired
    RemoteFailure.Network -> ConversationError.Network
    RemoteFailure.Unknown -> ConversationError.Unknown
}
