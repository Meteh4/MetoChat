@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.user

import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.toRemoteFailure
import com.metoly.metochat.core.model.user.DataExportError
import com.metoly.metochat.core.network.media.StorageRejectedException

internal fun Throwable.toDataExportError(): DataExportError = when (this) {
    is StorageRejectedException -> when (reason) {
        StorageRejectedException.Reason.NotFound -> DataExportError.ArchiveNotReady
        StorageRejectedException.Reason.Unauthorized -> DataExportError.SessionExpired
        StorageRejectedException.Reason.TooLarge,
        StorageRejectedException.Reason.UnsupportedType,
        -> DataExportError.Unknown
    }
    else -> toRemoteFailure().toDataExportError()
}

internal fun RemoteFailure.toDataExportError(): DataExportError = when (this) {
    is RemoteFailure.Domain -> when (code) {
        RemoteErrorCodes.DSAR_EXPORT_RATE_LIMITED -> DataExportError.RateLimited
        RemoteErrorCodes.DSAR_EXPORT_IN_PROGRESS -> DataExportError.AlreadyInProgress
        RemoteErrorCodes.DSAR_EXPORT_NOT_READY -> DataExportError.ArchiveNotReady
        RemoteErrorCodes.DSAR_EXPORT_INVALID_DELIVERY_METHOD -> DataExportError.InvalidDeliveryMethod
        else -> DataExportError.Unknown
    }
    RemoteFailure.SessionExpired -> DataExportError.SessionExpired
    RemoteFailure.Network -> DataExportError.Network
    RemoteFailure.Unknown -> DataExportError.Unknown
}
