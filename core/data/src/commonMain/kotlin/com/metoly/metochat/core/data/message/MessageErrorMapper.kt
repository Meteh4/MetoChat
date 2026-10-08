package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.toRemoteFailure
import com.metoly.metochat.core.model.message.MessageError

internal fun Throwable.toMessageError(): MessageError = when (val failure = toRemoteFailure()) {
    is RemoteFailure.Domain -> when (failure.code) {
        RemoteErrorCodes.CONVERSATION_NOT_FOUND -> MessageError.ConversationNotFound
        // The client validates text before sending, so a rejection here is unexpected.
        else -> MessageError.Unknown
    }
    RemoteFailure.SessionExpired -> MessageError.SessionExpired
    RemoteFailure.Network -> MessageError.Network
    RemoteFailure.Unknown -> MessageError.Unknown
}
