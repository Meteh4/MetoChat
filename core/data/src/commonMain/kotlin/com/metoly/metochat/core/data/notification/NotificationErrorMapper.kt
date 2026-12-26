@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.toRemoteFailure
import com.metoly.metochat.core.model.notification.NotificationError

internal fun Throwable.toNotificationError(): NotificationError = when (val failure = toRemoteFailure()) {
    is RemoteFailure.Domain -> when (failure.code) {
        RemoteErrorCodes.INVALID_DEVICE_TOKEN -> NotificationError.InvalidDevice
        else -> NotificationError.Unknown
    }
    RemoteFailure.SessionExpired -> NotificationError.SessionExpired
    RemoteFailure.Network -> NotificationError.Network
    RemoteFailure.Unknown -> NotificationError.Unknown
}
