package com.metoly.metochat.core.data.media

import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.toRemoteFailure
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.network.media.StoredFileNotFoundException
import io.github.jan.supabase.storage.StorageRestException

private const val HTTP_BAD_REQUEST = 400
private const val HTTP_NOT_FOUND = 404

internal fun Throwable.toMediaError(): MediaError = when {
    this is StoredFileNotFoundException -> MediaError.NotFound
    // Storage answers 400 "not found" for objects the user may not read.
    this is StorageRestException && (statusCode == HTTP_NOT_FOUND || statusCode == HTTP_BAD_REQUEST) -> MediaError.NotFound
    else -> when (toRemoteFailure()) {
        RemoteFailure.SessionExpired -> MediaError.SessionExpired
        RemoteFailure.Network -> MediaError.Network
        is RemoteFailure.Domain, RemoteFailure.Unknown -> MediaError.Unknown
    }
}
