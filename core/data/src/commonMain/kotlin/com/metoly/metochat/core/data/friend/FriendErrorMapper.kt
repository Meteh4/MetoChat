@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.friend

import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.toRemoteFailure
import com.metoly.metochat.core.model.friend.FriendError

internal fun Throwable.toFriendError(): FriendError = when (val failure = toRemoteFailure()) {
    is RemoteFailure.Domain -> when (failure.code) {
        RemoteErrorCodes.USER_NOT_FOUND -> FriendError.UserNotFound
        RemoteErrorCodes.CANNOT_ADD_SELF -> FriendError.CannotAddYourself
        RemoteErrorCodes.ALREADY_FRIENDS -> FriendError.AlreadyFriends
        RemoteErrorCodes.REQUEST_ALREADY_SENT -> FriendError.RequestAlreadySent
        RemoteErrorCodes.REQUEST_NOT_FOUND -> FriendError.RequestNotFound
        RemoteErrorCodes.USER_BLOCKED -> FriendError.Blocked
        else -> FriendError.Unknown
    }
    RemoteFailure.SessionExpired -> FriendError.SessionExpired
    RemoteFailure.Network -> FriendError.Network
    RemoteFailure.Unknown -> FriendError.Unknown
}
