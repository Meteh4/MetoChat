@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.group

import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.toRemoteFailure
import com.metoly.metochat.core.model.group.GroupError
import com.metoly.metochat.core.network.LegacyContentDisabledException
import com.metoly.metochat.core.network.media.StorageRejectedException

internal fun Throwable.toGroupError(): GroupError = when (this) {
    is GroupOperationException -> groupError
    is LegacyContentDisabledException -> GroupError.EncryptionUnavailable
    is StorageRejectedException -> when (reason) {
        StorageRejectedException.Reason.TooLarge -> GroupError.PhotoTooLarge
        StorageRejectedException.Reason.UnsupportedType -> GroupError.InvalidPhoto
        StorageRejectedException.Reason.NotFound -> GroupError.InvalidPhoto
        StorageRejectedException.Reason.Unauthorized -> GroupError.PermissionDenied
    }
    else -> when (val failure = toRemoteFailure()) {
        is RemoteFailure.Domain -> when (failure.code) {
            RemoteErrorCodes.CONVERSATION_NOT_FOUND,
            RemoteErrorCodes.MLS_CONVERSATION_NOT_FOUND -> GroupError.NotFound
            RemoteErrorCodes.DEVICE_SESSION_ENDED,
            RemoteErrorCodes.MLS_DEVICE_SESSION_REQUIRED -> GroupError.SessionExpired
            RemoteErrorCodes.MLS_EPOCH_CHANGED -> GroupError.AwaitingEncryption
            RemoteErrorCodes.MLS_ROSTER_CHANGED,
            RemoteErrorCodes.MLS_GROUP_RPC_REQUIRED -> GroupError.EncryptionUnavailable
            RemoteErrorCodes.INVALID_MESSAGE, RemoteErrorCodes.ATTACHMENT_MISSING -> GroupError.InvalidPhoto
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
}
