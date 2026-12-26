@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.presence

import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.toRemoteFailure
import com.metoly.metochat.core.model.presence.PresenceError

internal fun Throwable.toPresenceError(): PresenceError = toRemoteFailure().toPresenceError()

/** Also usable with a classified PostgREST failure, without constructing a Ktor response in tests. */
internal fun RemoteFailure.toPresenceError(): PresenceError = when (this) {
    is RemoteFailure.Domain -> when (code) {
        RemoteErrorCodes.INVALID_PRESENCE_VISIBILITY -> PresenceError.InvalidVisibility
        RemoteErrorCodes.DEVICE_SESSION_ENDED -> PresenceError.Unauthorized
        else -> PresenceError.Unknown
    }
    RemoteFailure.SessionExpired -> PresenceError.Unauthorized
    RemoteFailure.Network -> PresenceError.Network
    RemoteFailure.Unknown -> PresenceError.Unknown
}
