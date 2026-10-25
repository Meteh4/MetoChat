@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.friend

import com.metoly.metochat.core.data.common.BlockedAction
import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.logBlockedRefusal
import com.metoly.metochat.core.data.common.toRemoteFailure
import com.metoly.metochat.core.model.friend.FriendError

internal fun Throwable.toFriendError(): FriendError = toRemoteFailure().toFriendError()

/**
 * The typed reason of a failed call (ADR 0029 §3). Its one side effect is the diagnostic
 * [logBlockedRefusal] for `MC017`: the reason must be recorded for support, but never shown to the
 * sender. Keeping the overload on [RemoteFailure] makes the mapping directly testable.
 */
internal fun RemoteFailure.toFriendError(): FriendError = when (this) {
    is RemoteFailure.Domain -> when (code) {
        RemoteErrorCodes.USER_NOT_FOUND -> FriendError.UserNotFound
        RemoteErrorCodes.CANNOT_ADD_SELF -> FriendError.CannotAddYourself
        RemoteErrorCodes.ALREADY_FRIENDS -> FriendError.AlreadyFriends
        RemoteErrorCodes.REQUEST_ALREADY_SENT -> FriendError.RequestAlreadySent
        RemoteErrorCodes.REQUEST_NOT_FOUND -> FriendError.RequestNotFound
        RemoteErrorCodes.USER_BLOCKED -> {
            logBlockedRefusal(BlockedAction.Friendship)
            FriendError.Blocked
        }
        else -> FriendError.Unknown
    }
    RemoteFailure.SessionExpired -> FriendError.SessionExpired
    RemoteFailure.Network -> FriendError.Network
    RemoteFailure.Unknown -> FriendError.Unknown
}
