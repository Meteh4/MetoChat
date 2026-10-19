@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.conversation

import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.toRemoteFailure
import com.metoly.metochat.core.model.conversation.ConversationError

internal fun Throwable.toConversationError(): ConversationError = when (val failure = toRemoteFailure()) {
    is RemoteFailure.Domain -> when (failure.code) {
        RemoteErrorCodes.NOT_FRIENDS, RemoteErrorCodes.CANNOT_ADD_SELF -> ConversationError.NotFriends
        RemoteErrorCodes.USER_BLOCKED -> ConversationError.Blocked
        else -> ConversationError.Unknown
    }
    RemoteFailure.SessionExpired -> ConversationError.SessionExpired
    RemoteFailure.Network -> ConversationError.Network
    RemoteFailure.Unknown -> ConversationError.Unknown
}
