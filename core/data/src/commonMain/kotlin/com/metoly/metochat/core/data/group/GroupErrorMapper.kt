package com.metoly.metochat.core.data.group

import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.toRemoteFailure
import com.metoly.metochat.core.model.group.GroupError

internal fun Throwable.toGroupError(): GroupError = when (val failure = toRemoteFailure()) {
    is RemoteFailure.Domain -> when (failure.code) {
        RemoteErrorCodes.CONVERSATION_NOT_FOUND -> GroupError.NotFound
        RemoteErrorCodes.NOT_FRIENDS -> GroupError.MembersMustBeFriends
        RemoteErrorCodes.GROUP_MEMBER_REQUIRED -> GroupError.MemberRequired
        RemoteErrorCodes.GROUP_INVALID_TITLE -> GroupError.InvalidTitle
        RemoteErrorCodes.GROUP_PERMISSION_DENIED -> GroupError.PermissionDenied
        RemoteErrorCodes.GROUP_LAST_ADMINISTRATOR -> GroupError.LastAdministrator
        RemoteErrorCodes.GROUP_TOO_MANY_MEMBERS -> GroupError.TooManyMembers
        else -> GroupError.Unknown
    }
    RemoteFailure.SessionExpired -> GroupError.SessionExpired
    RemoteFailure.Network -> GroupError.Network
    RemoteFailure.Unknown -> GroupError.Unknown
}
