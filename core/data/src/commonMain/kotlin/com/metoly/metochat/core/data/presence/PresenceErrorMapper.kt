@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.presence

import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.toRemoteFailure
import com.metoly.metochat.core.model.presence.PresenceError

internal fun Throwable.toPresenceError(): PresenceError = when (val failure = toRemoteFailure()) {
    is RemoteFailure.Domain -> when (failure.code) {
        RemoteErrorCodes.INVALID_PRESENCE_VISIBILITY -> PresenceError.InvalidVisibility
        RemoteErrorCodes.DEVICE_SESSION_ENDED -> PresenceError.Unauthorized
        else -> PresenceError.Unknown
    }
    RemoteFailure.SessionExpired -> PresenceError.Unauthorized
    RemoteFailure.Network -> PresenceError.Network
    RemoteFailure.Unknown -> PresenceError.Unknown
}
