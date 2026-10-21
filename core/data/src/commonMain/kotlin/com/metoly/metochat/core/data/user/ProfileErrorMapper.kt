@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.user

import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.toRemoteFailure
import com.metoly.metochat.core.model.user.AccountDeletionError
import com.metoly.metochat.core.model.user.ProfileError
import com.metoly.metochat.core.network.media.StorageRejectedException
import io.github.jan.supabase.postgrest.exception.PostgrestRestException

/** Postgres SQLSTATE of a unique constraint violation: here always `profiles_username_key`. */
private const val UNIQUE_VIOLATION = "23505"

/** Thrown inside a profile operation to fail it with a specific [ProfileError]. */
internal class ProfileOperationException(val profileError: ProfileError, cause: Throwable? = null) : Exception(cause)

internal fun Throwable.toProfileError(): ProfileError = when (this) {
    is ProfileOperationException -> profileError
    is StorageRejectedException -> when (reason) {
        StorageRejectedException.Reason.TooLarge -> ProfileError.PhotoTooLarge
        StorageRejectedException.Reason.UnsupportedType -> ProfileError.InvalidPhoto
        StorageRejectedException.Reason.NotFound -> ProfileError.InvalidPhoto
        StorageRejectedException.Reason.Unauthorized -> ProfileError.SessionExpired
    }
    else -> if (this is PostgrestRestException && code == UNIQUE_VIOLATION) {
        ProfileError.UsernameTaken
    } else {
        when (toRemoteFailure()) {
            is RemoteFailure.Domain -> ProfileError.Unknown
            RemoteFailure.SessionExpired -> ProfileError.SessionExpired
            RemoteFailure.Network -> ProfileError.Network
            RemoteFailure.Unknown -> ProfileError.Unknown
        }
    }
}

internal fun Throwable.toAccountDeletionError(): AccountDeletionError = toRemoteFailure().toAccountDeletionError()

internal fun RemoteFailure.toAccountDeletionError(): AccountDeletionError = when (this) {
    is RemoteFailure.Domain -> when (code) {
        RemoteErrorCodes.ACCOUNT_DELETION_EMAIL_MISMATCH -> AccountDeletionError.EmailMismatch
        RemoteErrorCodes.ACCOUNT_DELETION_INVALID_CODE -> AccountDeletionError.InvalidOrExpiredCode
        else -> AccountDeletionError.Unknown
    }
    RemoteFailure.SessionExpired -> AccountDeletionError.SessionExpired
    RemoteFailure.Network -> AccountDeletionError.Network
    RemoteFailure.Unknown -> AccountDeletionError.Unknown
}
