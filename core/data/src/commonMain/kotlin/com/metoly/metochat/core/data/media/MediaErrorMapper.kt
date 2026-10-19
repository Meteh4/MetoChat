@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.toRemoteFailure
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.network.media.StorageRejectedException

internal fun Throwable.toMediaError(): MediaError = when (this) {
    is StorageRejectedException -> when (reason) {
        StorageRejectedException.Reason.NotFound -> MediaError.NotFound
        StorageRejectedException.Reason.Unauthorized -> MediaError.SessionExpired
        StorageRejectedException.Reason.TooLarge, StorageRejectedException.Reason.UnsupportedType -> MediaError.Unknown
    }
    else -> when (toRemoteFailure()) {
        RemoteFailure.SessionExpired -> MediaError.SessionExpired
        RemoteFailure.Network -> MediaError.Network
        is RemoteFailure.Domain, RemoteFailure.Unknown -> MediaError.Unknown
    }
}
