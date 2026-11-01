@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.media

import co.touchlab.kermit.Logger
import io.github.jan.supabase.exceptions.NotFoundRestException
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.exceptions.UnauthorizedRestException

/** How a Storage error response is handled. */
internal enum class StorageError { AlreadyExists, NotFound, TooLarge, UnsupportedType, Unauthorized, BadRequest, Other }

private const val HTTP_BAD_REQUEST = 400
private const val HTTP_UNAUTHORIZED = 401
private const val HTTP_NOT_FOUND = 404
private const val HTTP_CONFLICT = 409
private const val HTTP_PAYLOAD_TOO_LARGE = 413
private const val HTTP_UNSUPPORTED_MEDIA_TYPE = 415

private val log = Logger.withTag("Storage")

/**
 * Classifies a Storage error. supabase-kt has no Storage-specific exception: depending on the
 * Storage server version the HTTP status is either the real one (409, 413, ...) or always 400 with
 * the real status in the JSON body, which supabase-kt turns into [UnauthorizedRestException],
 * [NotFoundRestException] or a generic [RestException] whose text is the body's message. So the
 * HTTP status, the exception type and the error text are all checked.
 */
internal fun RestException.toStorageError(): StorageError {
    val text = "$error ${description.orEmpty()}"
    fun mentions(vararg markers: String) = markers.any { text.contains(it, ignoreCase = true) }
    return when {
        statusCode == HTTP_CONFLICT || mentions("Duplicate", "already exists") -> StorageError.AlreadyExists
        statusCode == HTTP_PAYLOAD_TOO_LARGE || mentions("EntityTooLarge", "too large", "maximum allowed size") ->
            StorageError.TooLarge
        statusCode == HTTP_UNSUPPORTED_MEDIA_TYPE || mentions("InvalidMimeType", "invalid_mime_type", "mime type") ->
            StorageError.UnsupportedType
        this is UnauthorizedRestException || statusCode == HTTP_UNAUTHORIZED || mentions("jwt") -> StorageError.Unauthorized
        mentions("Bucket not found") -> {
            log.e {
                "A message media bucket is missing: apply the pending Storage migrations " +
                    "(chat-media or mls-media) only after deployment review. See supabase/README.md."
            }
            StorageError.Other
        }
        this is NotFoundRestException || statusCode == HTTP_NOT_FOUND || mentions("not_found", "not found", "NoSuchKey") ->
            StorageError.NotFound
        statusCode == HTTP_BAD_REQUEST -> StorageError.BadRequest
        else -> StorageError.Other
    }
}

/**
 * The exception the data layer sees for a failed request for [path]: a [StorageRejectedException]
 * for the handled reasons, otherwise this exception. [badRequestMeansNotFound]: Storage answers a
 * plain 400 when a file the user may not read is requested.
 */
internal fun RestException.toStorageException(path: String, badRequestMeansNotFound: Boolean = false): Exception {
    val reason = when (toStorageError()) {
        StorageError.NotFound -> StorageRejectedException.Reason.NotFound
        StorageError.BadRequest -> if (badRequestMeansNotFound) StorageRejectedException.Reason.NotFound else null
        StorageError.TooLarge -> StorageRejectedException.Reason.TooLarge
        StorageError.UnsupportedType -> StorageRejectedException.Reason.UnsupportedType
        StorageError.Unauthorized -> StorageRejectedException.Reason.Unauthorized
        StorageError.AlreadyExists, StorageError.Other -> null
    }
    return if (reason == null) this else StorageRejectedException(reason, path, cause = this)
}
