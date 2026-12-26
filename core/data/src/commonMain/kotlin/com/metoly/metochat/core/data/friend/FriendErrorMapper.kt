@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.friend

import com.metoly.metochat.core.data.common.BlockedAction
import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.logBlockedRefusal
import com.metoly.metochat.core.data.common.toRemoteFailure
import com.metoly.metochat.core.model.friend.FriendError

/**
 * The boundary every real failure passes through. ADR 0029 §3: the block reason is recorded here,
 * once, in a Kermit line — never handed to a UI surface as a distinguishable sentence.
 */
internal fun Throwable.toFriendError(): FriendError =
    toRemoteFailure().toFriendError().also { error ->
        if (error == FriendError.Blocked) logBlockedRefusal(BlockedAction.Friendship)
    }

/**
 * A pure `when` over the sealed [RemoteFailure]: no side effects, so tests can assert the typed
 * reason directly. The diagnostic log belongs to `Throwable.toFriendError()`, not here.
 */
internal fun RemoteFailure.toFriendError(): FriendError = when (this) {
    is RemoteFailure.Domain -> when (code) {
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
