@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.user

import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.toRemoteFailure
import com.metoly.metochat.core.model.user.DeviceSessionError

internal fun Throwable.toDeviceSessionError(): DeviceSessionError = toRemoteFailure().toDeviceSessionError()

internal fun RemoteFailure.toDeviceSessionError(): DeviceSessionError = when (this) {
    is RemoteFailure.Domain -> when (code) {
        RemoteErrorCodes.DEVICE_SESSION_ENDED -> DeviceSessionError.SessionEnded
        RemoteErrorCodes.DEVICE_SESSION_NOT_FOUND -> DeviceSessionError.NotFound
        else -> DeviceSessionError.Unknown
    }
    RemoteFailure.SessionExpired -> DeviceSessionError.SessionExpired
    RemoteFailure.Network -> DeviceSessionError.Network
    RemoteFailure.Unknown -> DeviceSessionError.Unknown
}
